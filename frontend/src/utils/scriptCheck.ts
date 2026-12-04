import { parse } from '@babel/parser';

/** Parse only. Generated scripts must never run in the chat page. */
export function checkScript(source: string, closed: boolean, filename?: string): string {
  if (!closed) return '代码块尚未闭合';
  if (!source.trim()) return '脚本为空';
  try {
    parse(source, { sourceType: filename?.endsWith('.mjs') ? 'module' : filename?.endsWith('.cjs') ? 'commonjs' : 'unambiguous' });
    return 'JavaScript 语法通过';
  } catch (error) {
    const loc = (error as { loc?: { line: number; column: number } }).loc;
    return loc ? `JavaScript 语法错误 · 第 ${loc.line} 行第 ${loc.column + 1} 列` : 'JavaScript 语法错误';
  }
}
