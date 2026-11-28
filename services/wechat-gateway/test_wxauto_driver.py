"""Exercise sending evidence without Windows, the wxauto dependency, or a real account."""
import sys
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch
from configuration import Contact
from driver import Message, NotReady
from wxauto_driver import WxAutoDriver


class WxAutoSendTest(unittest.TestCase):
    def fixture(self):
        driver = WxAutoDriver()
        driver.gui = SimpleNamespace(SetForegroundWindow=Mock(), GetForegroundWindow=lambda: 42)
        value = SimpleNamespace(Value='')
        edit = SimpleNamespace(GetValuePattern=lambda: value, HasKeyboardFocus=True,
                               Click=Mock(), SendKeys=Mock())
        chat = SimpleNamespace(editbox=edit)
        driver._chat = Mock(return_value=(42, chat))
        driver.snapshot = Mock(side_effect=[[], [Message('new', 'hello', direction='self')]])
        clipboard = SimpleNamespace(SetClipboardText=lambda content: setattr(value, 'Value', content))
        return driver, edit, value, clipboard

    def test_local_echo_is_client_accepted_not_recipient_delivery(self):
        driver, edit, _, clipboard = self.fixture()
        with patch.dict(sys.modules, {'wxauto.utils': clipboard}):
            self.assertEqual('CLIENT_ACCEPTED', driver.send(Contact('f', 'fixture'), 'hello'))
        self.assertEqual(1, sum(call.args[0] == '{Enter}' for call in edit.SendKeys.call_args_list))

    def test_user_draft_is_preserved(self):
        driver, edit, value, _ = self.fixture()
        value.Value = 'unsent user text'
        with self.assertRaisesRegex(NotReady, 'CHAT_HAS_UNSENT_DRAFT'):
            driver.send(Contact('f', 'fixture'), 'hello')
        edit.SendKeys.assert_not_called()
        self.assertEqual('unsent user text', value.Value)

    def test_after_enter_window_disappearance_is_unknown(self):
        driver, edit, _, clipboard = self.fixture()
        driver.snapshot = Mock(side_effect=[[], NotReady('CHAT_WINDOW_NOT_VISIBLE')])
        with patch.dict(sys.modules, {'wxauto.utils': clipboard}):
            self.assertEqual('UNKNOWN', driver.send(Contact('f', 'fixture'), 'hello'))

    def test_focus_change_after_paste_never_presses_enter(self):
        driver, edit, _, clipboard = self.fixture()
        driver.gui.GetForegroundWindow = Mock(side_effect=[42, 99])
        with patch.dict(sys.modules, {'wxauto.utils': clipboard}):
            self.assertEqual('UNKNOWN', driver.send(Contact('f', 'fixture'), 'hello'))
        self.assertFalse(any(call.args[0] == '{Enter}' for call in edit.SendKeys.call_args_list))


if __name__ == '__main__':
    unittest.main()
