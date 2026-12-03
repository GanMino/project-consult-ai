import { describe, expect, it } from 'vitest';
import { splitThinkContent } from './thoughtParser';

describe('splitThinkContent', () => {
  it('passes plain markdown through untouched', () => {
    const res = splitThinkContent('## 结论\n\n系统正常运行。');
    expect(res.thoughts).toEqual([]);
    expect(res.answer).toBe('## 结论\n\n系统正常运行。');
    expect(res.isThinkingOpen).toBe(false);
  });

  it('extracts closed <think> blocks case-insensitively and trims leading gap', () => {
    const res = splitThinkContent('<THINK>\n先排查鉴权逻辑\n</THINK>\n\n最终结论如下。');
    expect(res.thoughts).toEqual(['先排查鉴权逻辑']);
    expect(res.answer).toBe('最终结论如下。');
    expect(res.isThinkingOpen).toBe(false);
  });

  it('captures unclosed <think> block during streaming without leaking to main answer', () => {
    const res = splitThinkContent('<think>正在梳理调用链...');
    expect(res.thoughts).toEqual(['正在梳理调用链...']);
    expect(res.answer).toBe('');
    expect(res.isThinkingOpen).toBe(true);
  });
});
