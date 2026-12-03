import { beforeEach, describe, expect, it } from 'vitest';
import { createPinia, setActivePinia } from 'pinia';
import { useUiStore } from './ui';

describe('useUiStore', () => {
  beforeEach(() => {
    localStorage.clear();
    document.body.className = '';
    setActivePinia(createPinia());
  });

  it('defaults to light theme and vfx enabled', () => {
    const store = useUiStore();
    store.init();

    expect(store.theme).toBe('light');
    expect(store.vfxEnabled).toBe(true);
    expect(document.body.classList.contains('dark')).toBe(false);
  });

  it('toggles theme and persists across reloads', () => {
    const store = useUiStore();
    store.init();
    store.toggleTheme();

    expect(store.theme).toBe('dark');
    expect(document.body.classList.contains('dark')).toBe(true);
    expect(localStorage.getItem('consult-ai.theme')).toBe('dark');

    setActivePinia(createPinia());
    const reloaded = useUiStore();
    reloaded.init();
    expect(reloaded.theme).toBe('dark');
    expect(document.body.classList.contains('dark')).toBe(true);
  });

  it('toggles vfx state and persists across reloads', () => {
    const store = useUiStore();
    store.init();
    store.toggleVfx();

    expect(store.vfxEnabled).toBe(false);
    expect(localStorage.getItem('consult-ai.vfx')).toBe('false');

    setActivePinia(createPinia());
    const reloaded = useUiStore();
    reloaded.init();
    expect(reloaded.vfxEnabled).toBe(false);
  });
});
