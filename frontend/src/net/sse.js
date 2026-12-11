/**
 * 任务事件流的浏览器端封装。
 *
 * 为什么不用原生 EventSource：
 * EventSource 不能带 Authorization 头，只能把 token 塞进 URL（会进日志、进历史），
 * 所以这里用 fetch + ReadableStream 自己按 SSE 格式解析。
 *
 * 用法：
 *   const stop = openTaskStream(taskId, {
 *     headers: { Authorization: `Bearer ${token}` },
 *     onEvent: (event) => {...},
 *     onError: (err) => {...},
 *     onClose: () => {...},
 *   })
 *   stop() // 提前取消
 *
 * @param {number|string} taskId
 * @param {{headers?: Object, baseUrl?: string, onEvent?: Function, onError?: Function, onClose?: Function}} options
 * @returns {Function} abort 函数
 */
export function openTaskStream(taskId, options = {}) {
  const { headers = {}, baseUrl = '', onEvent, onError, onClose } = options
  const controller = new AbortController()
  const url = `${baseUrl}/api/agent/task/${taskId}/stream`

  ;(async () => {
    try {
      const response = await fetch(url, {
        headers: { ...headers, Accept: 'text/event-stream' },
        signal: controller.signal,
      })
      if (!response.ok) {
        let message = `HTTP ${response.status}`
        try {
          const body = await response.json()
          message = body.message || message
        } catch (ignored) {
          // 响应体不是 JSON 时保留 HTTP 状态码
        }
        throw new Error(message)
      }
      if (!response.body) {
        throw new Error('当前浏览器不支持流式响应')
      }

      const reader = response.body.getReader()
      const decoder = new TextDecoder('utf-8')
      let buffer = ''
      while (true) {
        const { value, done } = await reader.read()
        if (done) {
          break
        }
        buffer += decoder.decode(value, { stream: true })
        // SSE 以空行分隔事件；一个事件里可能有多个 data: 行
        let boundary
        while ((boundary = buffer.indexOf('\n\n')) >= 0) {
          const raw = buffer.slice(0, boundary)
          buffer = buffer.slice(boundary + 2)
          const data = raw
            .split('\n')
            .filter((line) => line.startsWith('data:'))
            .map((line) => line.slice(5).trim())
            .join('\n')
          if (!data) {
            continue
          }
          try {
            onEvent?.(JSON.parse(data))
          } catch (e) {
            console.warn('SSE 事件解析失败', e, raw)
          }
        }
      }
      onClose?.()
    } catch (error) {
      if (error.name === 'AbortError') {
        return
      }
      onError?.(error)
    }
  })()

  return () => controller.abort()
}
