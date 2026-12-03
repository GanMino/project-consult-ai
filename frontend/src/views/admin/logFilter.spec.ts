import { describe, expect, it } from 'vitest';
import {
  buildCallLogQueryParams,
  createEmptyLogFilter,
  formatLatency,
  formatTokenPair
} from './logFilter';

describe('logFilter helpers', () => {
  it('omits empty filters and converts timeRange to ISO timestamps', () => {
    const filter = createEmptyLogFilter();
    filter.modelName = '  deepseek-chat  ';
    filter.status = 'FAILED';
    filter.callType = 'ASK';
    filter.timeRange = [
      new Date('2026-12-01T00:00:00.000Z'),
      new Date('2026-12-02T12:00:00.000Z')
    ];

    const query = buildCallLogQueryParams(filter, 1, 20);
    expect(query).toEqual({
      page: 1,
      size: 20,
      modelName: 'deepseek-chat',
      status: 'FAILED',
      callType: 'ASK',
      from: '2026-12-01T00:00:00.000Z',
      to: '2026-12-02T12:00:00.000Z'
    });
    expect(query).not.toHaveProperty('projectId');
  });

  it('formats nullable token counts and latency safely', () => {
    expect(formatTokenPair(null, null)).toBe('-');
    expect(formatTokenPair(120, 45)).toBe('120 / 45');
    expect(formatTokenPair(120, null)).toBe('120 / -');
    expect(formatLatency(418)).toBe('418 ms');
  });
});
