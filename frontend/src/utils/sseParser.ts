export interface SseFrame {
  event: string;
  data: string;
}

/**
 * Incremental Server-Sent Events parser handling chunked frames, multi-line data, and comment heartbeats.
 */
export class SseParser {
  private buffer = '';

  push(chunk: string): SseFrame[] {
    this.buffer += chunk.replace(/\r\n/g, '\n');
    const frames: SseFrame[] = [];

    while (true) {
      const idx = this.buffer.indexOf('\n\n');
      if (idx === -1) {
        break;
      }
      const rawBlock = this.buffer.slice(0, idx);
      this.buffer = this.buffer.slice(idx + 2);
      const parsed = this.parseBlock(rawBlock);
      if (parsed) {
        frames.push(parsed);
      }
    }
    return frames;
  }

  flush(): SseFrame[] {
    if (!this.buffer.trim()) {
      this.buffer = '';
      return [];
    }
    const parsed = this.parseBlock(this.buffer);
    this.buffer = '';
    return parsed ? [parsed] : [];
  }

  private parseBlock(block: string): SseFrame | null {
    let eventName = 'message';
    const dataLines: string[] = [];

    for (const line of block.split('\n')) {
      if (!line || line.startsWith(':')) {
        continue;
      }
      const colonIdx = line.indexOf(':');
      const field = colonIdx === -1 ? line : line.slice(0, colonIdx);
      let value = colonIdx === -1 ? '' : line.slice(colonIdx + 1);
      if (value.startsWith(' ')) {
        value = value.slice(1);
      }
      if (field === 'event') {
        eventName = value;
      } else if (field === 'data') {
        dataLines.push(value);
      }
    }

    if (dataLines.length === 0) {
      return null;
    }
    return {
      event: eventName,
      data: dataLines.join('\n')
    };
  }
}
