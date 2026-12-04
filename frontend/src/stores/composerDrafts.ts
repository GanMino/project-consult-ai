import { computed, reactive, watch, type Ref } from 'vue';

interface Draft { text: string; files: File[] }
let connection: Promise<IDBDatabase> | undefined;

function database() {
  if (!connection) {
    connection = new Promise<IDBDatabase>((resolve, reject) => {
      const req = indexedDB.open('consult-ai-composer-drafts', 1);
      req.onupgradeneeded = () => req.result.createObjectStore('drafts');
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => reject(req.error);
    });
  }
  return connection;
}

export function useComposerDrafts(key: Ref<string>) {
  const cache = reactive(new Map<string, Draft>());
  const revisions = new Map<string, number>();
  const hydrated = new Set<string>();
  const get = (k: string): Draft => cache.get(k) ?? { text: '', files: [] };

  async function load(k: string) {
    if (!k || hydrated.has(k)) return;
    try {
      const db = await database();
      const store = db.transaction('drafts').objectStore('drafts');
      for (const field of ['text', 'files'] as const) {
        const storageKey = k + '/' + field;
        const req = store.get(storageKey);
        req.onsuccess = () => {
          if (!revisions.has(storageKey) && req.result !== undefined) {
            cache.set(k, { ...get(k), [field]: req.result });
          }
        };
      }
      hydrated.add(k);
    } catch { /* Keep drafts in memory when browser storage is unavailable. */ }
  }

  async function save<F extends keyof Draft>(k: string, field: F, value: Draft[F]) {
    if (!k) return;
    const storageKey = k + '/' + field;
    const rev = (revisions.get(storageKey) ?? 0) + 1;
    revisions.set(storageKey, rev);
    cache.set(k, { ...get(k), [field]: value });
    try {
      const db = await database();
      if (revisions.get(storageKey) !== rev) return;
      const store = db.transaction('drafts', 'readwrite').objectStore('drafts');
      // Files are structured-cloned only when the selection changes, independently of keystrokes.
      if (value.length) store.put(Array.isArray(value) ? Array.from(value) : value, storageKey);
      else store.delete(storageKey);
    } catch { /* The in-memory draft is still usable. */ }
  }

  watch(key, load, { immediate: true });
  const draft = computed({ get: () => get(key.value).text, set: (v: string) => { void save(key.value, 'text', v); } });
  const files = computed({ get: () => get(key.value).files, set: (v: File[]) => { void save(key.value, 'files', v); } });
  function clearDraft(k: string) {
    void save(k, 'text', '');
    void save(k, 'files', []);
  }
  function clearIfSent(k: string, sentText: string, sentFiles: File[]) {
    const current = get(k);
    if (current.text === sentText && current.files.length === sentFiles.length &&
        current.files.every((file, i) => file === sentFiles[i])) clearDraft(k);
  }
  return { draft, files, clearIfSent, clearDraft };
}
