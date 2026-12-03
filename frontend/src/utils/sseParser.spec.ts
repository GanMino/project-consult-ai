import { describe, expect, it } from 'vitest';
import { SseParser } from './sseParser';

describe('SseParser', () => {
  it('parses chunked events and ignores heartbeat comments', () => {
    const parser = new SseParser();

    expect(parser.push(': heartbeat\n\n')).toEqual([]);

    const part1 = parser.push('event: tool\ndata: {"step":1,"tool":');
    expect(part1).toEqual([]);

    const part2 = parser.push('"read_file"}\n\nevent: delta\ndata: {"text":"hi"}\n\n');
    expect(part2).toEqual([
      { event: 'tool', data: '{"step":1,"tool":"read_file"}' },
      { event: 'delta', data: '{"text":"hi"}' }
    ]);

    const part3 = parser.push('event: done\ndata: {"messageId":"m1"}');
    expect(part3).toEqual([]);
    expect(parser.flush()).toEqual([{ event: 'done', data: '{"messageId":"m1"}' }]);
  });
});
