/**
 * Lightweight Sakuga VFX Canvas engine adapted from tools-prototype/sakuga/core.js.
 * Triggers subtle bursts and sparkles only on key actions and respects manual/OS motion controls.
 */

type ThemeMode = 'light' | 'dark';

interface ThemePalette {
  line: string;
  accent: string;
  fill: string;
  shade: string;
}

interface Particle {
  t: number;
  life: number;
  draw: (progress: number) => void;
}

const THEMES: Record<ThemeMode, ThemePalette> = {
  light: {
    line: '#5a4fd8',
    accent: '#ff5fa8',
    fill: '#ffffff',
    shade: '#b8b3ff'
  },
  dark: {
    line: '#a7a2ff',
    accent: '#ff69b4',
    fill: '#2a2652',
    shade: '#4c4690'
  }
};

class SakugaFxEngine {
  private palette: ThemePalette = { ...THEMES.light };
  private enabled = true;
  private reducedMotion = false;
  private canvas: HTMLCanvasElement | null = null;
  private ctx: CanvasRenderingContext2D | null = null;
  private live: Particle[] = [];
  private running = false;
  private lastTs = 0;
  private dpr = 1;

  constructor() {
    if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
      const mql = window.matchMedia('(prefers-reduced-motion: reduce)');
      this.reducedMotion = mql.matches;
      mql.addEventListener?.('change', (e) => {
        this.reducedMotion = e.matches;
      });
      window.addEventListener('resize', () => this.resize());
    }
  }

  setTheme(mode: ThemeMode): void {
    this.palette = { ...THEMES[mode] };
  }

  setEnabled(enabled: boolean): void {
    this.enabled = enabled;
    if (!enabled) {
      this.live = [];
    }
  }

  isActive(): boolean {
    return this.enabled && !this.reducedMotion && typeof document !== 'undefined';
  }

  burstAt(target: HTMLElement | null): void {
    if (!this.isActive() || !target) return;
    const rect = target.getBoundingClientRect();
    const cx = rect.left + rect.width / 2;
    const cy = rect.top + rect.height / 2;
    const rays = 8;

    for (let i = 0; i < rays; i++) {
      const angle = (Math.PI * 2 * i) / rays + (Math.random() - 0.5) * 0.25;
      const dist = 18 + Math.random() * 18;
      const color = i % 2 === 0 ? this.palette.accent : this.palette.line;
      this.spawn(0.32, (p) => {
        const ctx = this.ctx;
        if (!ctx) return;
        const ease = 1 - Math.pow(1 - p, 3);
        const r1 = 6 + ease * dist;
        const r2 = r1 + 6 * (1 - p);
        ctx.strokeStyle = color;
        ctx.lineWidth = 2.5 * (1 - p * 0.5);
        ctx.beginPath();
        ctx.moveTo(cx + Math.cos(angle) * r1, cy + Math.sin(angle) * r1);
        ctx.lineTo(cx + Math.cos(angle) * r2, cy + Math.sin(angle) * r2);
        ctx.stroke();
      });
    }
  }

  kiraAt(target: HTMLElement | null): void {
    if (!this.isActive() || !target) return;
    const rect = target.getBoundingClientRect();
    const cx = rect.left + rect.width / 2;
    const cy = rect.top + rect.height / 2;

    this.spawn(0.42, (p) => {
      const ctx = this.ctx;
      if (!ctx) return;
      const scale = Math.sin(p * Math.PI);
      const r = 10 * scale;
      if (r <= 0.5) return;
      ctx.save();
      ctx.translate(cx, cy - p * 12);
      ctx.fillStyle = this.palette.accent;
      ctx.strokeStyle = this.palette.line;
      ctx.lineWidth = 1.5;
      ctx.beginPath();
      ctx.moveTo(0, -r);
      ctx.lineTo(r * 0.32, -r * 0.32);
      ctx.lineTo(r, 0);
      ctx.lineTo(r * 0.32, r * 0.32);
      ctx.lineTo(0, r);
      ctx.lineTo(-r * 0.32, r * 0.32);
      ctx.lineTo(-r, 0);
      ctx.lineTo(-r * 0.32, -r * 0.32);
      ctx.closePath();
      ctx.fill();
      ctx.stroke();
      ctx.restore();
    });
  }

  private ensureCanvas(): void {
    if (this.canvas || typeof document === 'undefined' || !document.body) return;
    const canvas = document.createElement('canvas');
    canvas.setAttribute('aria-hidden', 'true');
    canvas.style.cssText =
      'position:fixed;inset:0;width:100vw;height:100vh;pointer-events:none;z-index:9999;';
    document.body.appendChild(canvas);
    this.canvas = canvas;
    this.ctx = canvas.getContext('2d');
    this.resize();
  }

  private resize(): void {
    if (!this.canvas || typeof window === 'undefined') return;
    this.dpr = Math.min(2, window.devicePixelRatio || 1);
    this.canvas.width = Math.round(window.innerWidth * this.dpr);
    this.canvas.height = Math.round(window.innerHeight * this.dpr);
  }

  private spawn(life: number, draw: (progress: number) => void): void {
    this.ensureCanvas();
    if (!this.ctx) return;
    this.live.push({ t: 0, life, draw });
    if (!this.running) {
      this.running = true;
      this.lastTs = performance.now();
      requestAnimationFrame((ts) => this.tick(ts));
    }
  }

  private tick(ts: number): void {
    const dt = Math.min(0.034, Math.max(0.001, (ts - this.lastTs) / 1000));
    this.lastTs = ts;
    const ctx = this.ctx;
    const canvas = this.canvas;
    if (!ctx || !canvas) {
      this.running = false;
      return;
    }

    ctx.setTransform(this.dpr, 0, 0, this.dpr, 0, 0);
    ctx.clearRect(0, 0, canvas.width / this.dpr, canvas.height / this.dpr);
    ctx.lineCap = 'round';
    ctx.lineJoin = 'round';

    this.live = this.live.filter((p) => {
      p.t += dt;
      return p.t < p.life;
    });

    for (const p of this.live) {
      ctx.save();
      p.draw(p.t / p.life);
      ctx.restore();
    }

    if (this.live.length > 0) {
      requestAnimationFrame((next) => this.tick(next));
    } else {
      this.running = false;
    }
  }
}

export const sakugaFx = new SakugaFxEngine();
