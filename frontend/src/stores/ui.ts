import { defineStore } from 'pinia';
import { ref } from 'vue';
import { sakugaFx } from '@/utils/sakuga-fx';

export type ThemeMode = 'light' | 'dark';

const THEME_KEY = 'consult-ai.theme';
const VFX_KEY = 'consult-ai.vfx';

function readStoredTheme(): ThemeMode {
  if (typeof localStorage === 'undefined') return 'light';
  return localStorage.getItem(THEME_KEY) === 'dark' ? 'dark' : 'light';
}

function readStoredVfx(): boolean {
  if (typeof localStorage === 'undefined') return true;
  return localStorage.getItem(VFX_KEY) !== 'false';
}

export const useUiStore = defineStore('ui', () => {
  const theme = ref<ThemeMode>('light');
  const vfxEnabled = ref<boolean>(true);

  function applyTheme(next: ThemeMode): void {
    theme.value = next;
    if (typeof document !== 'undefined' && document.body) {
      document.body.classList.toggle('dark', next === 'dark');
    }
    if (typeof localStorage !== 'undefined') {
      localStorage.setItem(THEME_KEY, next);
    }
    sakugaFx.setTheme(next);
  }

  function applyVfx(enabled: boolean): void {
    vfxEnabled.value = enabled;
    if (typeof localStorage !== 'undefined') {
      localStorage.setItem(VFX_KEY, String(enabled));
    }
    sakugaFx.setEnabled(enabled);
  }

  function init(): void {
    applyTheme(readStoredTheme());
    applyVfx(readStoredVfx());
  }

  function toggleTheme(): void {
    applyTheme(theme.value === 'light' ? 'dark' : 'light');
  }

  function toggleVfx(): void {
    applyVfx(!vfxEnabled.value);
  }

  return {
    theme,
    vfxEnabled,
    init,
    toggleTheme,
    toggleVfx,
    applyTheme,
    applyVfx
  };
});
