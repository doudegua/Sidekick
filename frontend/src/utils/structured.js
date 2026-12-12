/**
 * 解析 agent 的结构化输出。
 *
 * 模型偶尔会输出不合格的 JSON（最常见的是数组/字段之间漏逗号、结尾多逗号、
 * 外面套 markdown 代码块）。这里按"洗一遍再解析"的顺序处理：
 *   1. 去掉 markdown 代码围栏
 *   2. 截取第一个 { 到最后一个 } 之间的内容
 *   3. 删除尾随逗号
 *   4. 在已知字段之间补逗号（只针对 summary/findings/risks/actions/citations，
 *      避免误伤字符串内容）
 *   5. JSON.parse，失败则返回 null，让调用方回退成纯文本展示
 *
 * 不追求 100% 修复：结构化卡片是增强，解析失败时展示原文也比空白好。
 * @param {string} text
 * @returns {object|null}
 */
export function parseStructured(text) {
  if (!text || typeof text !== 'string') return null
  let cleaned = text.trim()

  const fence = cleaned.match(/```(?:json)?\s*([\s\S]*?)```/i)
  if (fence) {
    cleaned = fence[1].trim()
  }
  const start = cleaned.indexOf('{')
  const end = cleaned.lastIndexOf('}')
  if (start < 0 || end <= start) return null
  cleaned = cleaned.slice(start, end + 1)

  const direct = tryParse(cleaned)
  if (direct) return direct

  const repaired = cleaned
      // 尾随逗号：{"a":1,} / [1,2,]
      .replace(/,\s*([}\]])/g, '$1')
      // 已知字段之间漏逗号：...]  "risks": ...
      .replace(/([}\]])\s*"(summary|findings|risks|actions|citations)"\s*:/g, '$1,"$2":')
  const fixed = tryParse(repaired)
  if (fixed) return fixed

  // 最后再试一次：把裸换行替换成空格（字符串里未转义的换行会让 JSON 非法）
  return tryParse(repaired.replace(/\n/g, ' '))
}

function tryParse(text) {
  try {
    const value = JSON.parse(text)
    return value && typeof value === 'object' && !Array.isArray(value) ? value : null
  } catch (e) {
    return null
  }
}
