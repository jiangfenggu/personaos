"""Pinned wxauto adapter: bind existing independent windows, never fuzzy-search."""
import ctypes
import os
import time
from driver import Message, NotReady


class WxAutoDriver:
    def connect(self, config):
        if os.name != 'nt':
            raise NotReady('WINDOWS_REQUIRED')
        import pythoncom
        pythoncom.CoInitialize()
        self.com = pythoncom
        import win32gui
        import win32process
        import win32api
        import psutil
        from wxauto import uiautomation as uia
        from wxauto.elements import ChatWnd
        from wxauto.utils import wxlog
        wxlog.disabled = True  # Upstream defaults to DEBUG and logs full message text.
        self.gui, self.process, self.api, self.psutil = win32gui, win32process, win32api, psutil
        self.uia, self.chat_type, self.config = uia, ChatWnd, config
        self.chats = {}
        mains = self._windows('WeChatMainWndForPC')
        if len(mains) != 1:
            raise NotReady('EXACTLY_ONE_WECHAT_ACCOUNT_REQUIRED')
        self.main = mains[0]
        self.pid = win32process.GetWindowThreadProcessId(self.main)[1]
        self.created = psutil.Process(self.pid).create_time()
        info = win32api.GetFileVersionInfo(psutil.Process(self.pid).exe(), '\\')
        version = '.'.join(str(n) for n in (info['FileVersionMS'] >> 16, info['FileVersionMS'] & 65535,
                                           info['FileVersionLS'] >> 16, info['FileVersionLS'] & 65535))
        if version != config.expected_version:
            raise NotReady('WECHAT_VERSION_MISMATCH')
        self._account()

    def _windows(self, cls, title=None):
        result = []
        def visit(hwnd, _):
            if self.gui.GetClassName(hwnd) == cls and (title is None or self.gui.GetWindowText(hwnd) == title):
                result.append(hwnd)
        self.gui.EnumWindows(visit, None)
        return result

    @staticmethod
    def _desktop():
        user = ctypes.WinDLL('user32', use_last_error=True)
        user.OpenInputDesktop.argtypes = [ctypes.c_ulong, ctypes.c_bool, ctypes.c_ulong]
        user.OpenInputDesktop.restype = ctypes.c_void_p
        user.GetUserObjectInformationW.argtypes = [ctypes.c_void_p, ctypes.c_int, ctypes.c_void_p,
                                                  ctypes.c_ulong, ctypes.POINTER(ctypes.c_ulong)]
        user.CloseDesktop.argtypes = [ctypes.c_void_p]
        desktop = user.OpenInputDesktop(0, False, 0x0001)
        if not desktop:
            raise NotReady('DESKTOP_LOCKED')
        try:
            name = ctypes.create_unicode_buffer(256)
            needed = ctypes.c_ulong()
            if (not user.GetUserObjectInformationW(desktop, 2, name, ctypes.sizeof(name), ctypes.byref(needed))
                    or name.value.casefold() != 'default'):
                raise NotReady('DESKTOP_LOCKED')
        finally:
            user.CloseDesktop(desktop)

    def _account(self):
        self._desktop()
        if self._windows('WeChatMainWndForPC') != [self.main]:
            raise NotReady('ACCOUNT_WINDOW_CHANGED')
        if self.psutil.Process(self.pid).create_time() != self.created:
            raise NotReady('ACCOUNT_PROCESS_CHANGED')
        root = self.uia.ControlFromHandle(self.main)
        panes = [node for node in root.GetChildren() if not node.ClassName]
        try:
            navigation = panes[0].GetFirstChildControl().GetChildren()[0]
            nickname = navigation.ButtonControl().Name
        except Exception:
            raise NotReady('ACCOUNT_UI_UNSUPPORTED') from None
        if nickname != self.config.expected_account_name:
            raise NotReady('ACCOUNT_NAME_MISMATCH')

    def _chat(self, contact):
        self._account()
        matches = self._windows('ChatWnd', contact.title)
        if len(matches) != 1:
            raise NotReady('OPEN_ONE_EXACT_CHAT_WINDOW')
        hwnd = matches[0]
        if self.process.GetWindowThreadProcessId(hwnd)[1] != self.pid:
            raise NotReady('CHAT_ACCOUNT_MISMATCH')
        if self.gui.IsIconic(hwnd) or not self.gui.IsWindowVisible(hwnd):
            raise NotReady('CHAT_WINDOW_NOT_VISIBLE')
        if contact.id in self.chats:
            previous, chat = self.chats[contact.id]
            if previous != hwnd:
                raise NotReady('CHAT_REOPENED_RESTART_REQUIRED')
        else:
            chat = self.chat_type(contact.title, 'cn')
            if chat.UiaAPI.NativeWindowHandle != hwnd:
                raise NotReady('CHAT_BINDING_MISMATCH')
            self.chats[contact.id] = hwnd, chat
        return hwnd, chat

    def snapshot(self, contact):
        _, chat = self._chat(contact)
        result = []
        media = ('[图片]', '[文件]', '[语音]', '[视频]', '[动画表情]', '[链接]', '[小程序]')
        for row in chat.GetAllMessage(savepic=False, savefile=False, savevoice=False):
            result.append(Message(str(row.id), row.content, getattr(row, 'sender', ''), row.type,
                                  'media' if row.content.startswith(media) else 'text'))
        return result

    def send(self, contact, content):
        hwnd, chat = self._chat(contact)
        before = {m.id for m in self.snapshot(contact)}
        # Never erase a user's draft or append to it. Empty editor is a precondition.
        if chat.editbox.GetValuePattern().Value:
            raise NotReady('CHAT_HAS_UNSENT_DRAFT')
        self.gui.SetForegroundWindow(hwnd)
        chat.editbox.Click(simulateMove=False)
        if self.gui.GetForegroundWindow() != hwnd or not chat.editbox.HasKeyboardFocus:
            raise NotReady('CHAT_FOCUS_UNAVAILABLE')
        # Paste once, verify literal contents and focus, then press Enter once.
        from wxauto.utils import SetClipboardText
        SetClipboardText(content)
        chat.editbox.SendKeys('{Ctrl}v', waitTime=0.1)
        if (self.gui.GetForegroundWindow() != hwnd or not chat.editbox.HasKeyboardFocus
                or chat.editbox.GetValuePattern().Value.replace('\r\n', '\n') != content.replace('\r\n', '\n')):
            return 'UNKNOWN'
        self._chat(contact)
        try:
            chat.editbox.SendKeys('{Enter}', waitTime=0.1)
            deadline = time.monotonic() + 3
            while time.monotonic() < deadline:
                for message in self.snapshot(contact):
                    if message.id not in before and message.direction == 'self' and message.content == content:
                        # Local echo is not a delivery receipt or a read receipt.
                        return 'CLIENT_ACCEPTED'
                time.sleep(0.1)
        except Exception:
            return 'UNKNOWN'  # After Enter, even a closed window cannot prove non-delivery.
        return 'UNKNOWN'

    def close(self):
        if hasattr(self, 'com'):
            self.com.CoUninitialize()
