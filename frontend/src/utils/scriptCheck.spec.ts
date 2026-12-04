import { describe, expect, it } from 'vitest';
import { checkScript } from './scriptCheck';

describe('generated script validation', () => {
  it('distinguishes open fences, invalid code, and valid modules', () => {
    expect(checkScript('const x = 1;', false)).toContain('未闭合');
    expect(checkScript('function f() {', true)).toContain('语法错误');
    expect(checkScript('export const x = 1;', true, 'example.mjs')).toContain('语法通过');
  });
  it('parses without running the program', () => {
    expect(checkScript('throw new Error("must never run");', true)).toContain('语法通过');
  });
});
