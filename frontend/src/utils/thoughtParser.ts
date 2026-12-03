export interface ParsedAssistantOutput {
  thoughts: string[];
  answer: string;
  isThinkingOpen: boolean;
}

const THINK_OPEN_RE = /<think>/gi;
const THINK_CLOSE_RE = /<\/think>/gi;

/**
 * Splits LLM `<think>...</think>` blocks out of the main answer so reasoning models
 * automatically fold into the collapsible thinking section even mid-stream.
 */
export function splitThinkContent(raw: string): ParsedAssistantOutput {
  if (!raw) {
    return { thoughts: [], answer: '', isThinkingOpen: false };
  }

  const thoughts: string[] = [];
  const answerParts: string[] = [];
  let cursor = 0;
  let isThinkingOpen = false;

  while (cursor < raw.length) {
    THINK_OPEN_RE.lastIndex = cursor;
    const openMatch = THINK_OPEN_RE.exec(raw);
    if (!openMatch) {
      answerParts.push(raw.slice(cursor));
      break;
    }

    if (openMatch.index > cursor) {
      answerParts.push(raw.slice(cursor, openMatch.index));
    }

    const contentStart = openMatch.index + openMatch[0].length;
    THINK_CLOSE_RE.lastIndex = contentStart;
    const closeMatch = THINK_CLOSE_RE.exec(raw);

    if (!closeMatch) {
      const partialThought = raw.slice(contentStart).trim();
      if (partialThought) {
        thoughts.push(partialThought);
      }
      isThinkingOpen = true;
      break;
    }

    const thoughtBody = raw.slice(contentStart, closeMatch.index).trim();
    if (thoughtBody) {
      thoughts.push(thoughtBody);
    }
    cursor = closeMatch.index + closeMatch[0].length;
  }

  const answer = answerParts.join('').replace(/^\s*\n+/, '');
  return { thoughts, answer, isThinkingOpen };
}
