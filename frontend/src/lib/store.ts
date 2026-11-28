import { create } from 'zustand';

interface ConsoleState {
  activeView: string;
  selectedTaskId: string;
  activeMaskId: string;
  selectedProfileId: string;
  setActiveView: (view: string) => void;
  setSelectedTaskId: (taskId: string) => void;
  setActiveMaskId: (maskId: string) => void;
  setSelectedProfileId: (profileId: string) => void;
}

export const useConsoleStore = create<ConsoleState>((set) => ({
  activeView: 'dashboard',
  selectedTaskId: '',
  activeMaskId: '',
  selectedProfileId: '',
  setActiveView: (activeView) => set({ activeView }),
  setSelectedTaskId: (selectedTaskId) => set({ selectedTaskId }),
  setActiveMaskId: (activeMaskId) => set({ activeMaskId }),
  setSelectedProfileId: (selectedProfileId) => set({ selectedProfileId })
}));
