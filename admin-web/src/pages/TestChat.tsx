import { useState, useRef, useEffect, useCallback } from 'react'
import { Send, Trash2, Image, Video, MessageSquare, Copy, Check, Loader2, Wifi, WifiOff, Upload, X } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Textarea } from '@/components/ui/textarea'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Badge } from '@/components/ui/badge'
import { Switch } from '@/components/ui/switch'
import { ScrollArea } from '@/components/ui/scroll-area'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { cn } from '@/lib/utils'

interface Message {
  id: string
  role: 'user' | 'assistant' | 'system'
  content: string
  mediaUrl?: string
  mediaType?: 'image' | 'video'
  reasoning?: string
  timestamp: number
}

type ChatMode = 'chat' | 'image' | 'video'

interface Preset {
  label: string
  model: string
  mode: ChatMode
  size?: string
}

const PRESETS: Preset[] = [
  { label: '对话 (qwen3-max)', model: 'qwen', mode: 'chat' },
  { label: '对话 (Thinking)', model: 'qwen-thinking', mode: 'chat' },
  { label: '对话 (Search)', model: 'qwen-search', mode: 'chat' },
  { label: '生图 (t2i)', model: 'qwen-image', mode: 'image', size: '16:9' },
  { label: '生图 + 参考', model: 'qwen-image', mode: 'image', size: '16:9' },
  { label: '生视频 (t2v)', model: 'qwen-video', mode: 'video', size: '16:9' },
  { label: '生视频 (i2v)', model: 'qwen-video', mode: 'video', size: '16:9' },
]

const SIZE_OPTIONS = ['1:1', '4:3', '3:4', '16:9', '9:16']

export function TestChat() {
  const [baseUrl, setBaseUrl] = useState(window.location.origin || 'http://127.0.0.1:8080')
  const [apiKey, setApiKey] = useState('')
  const [model, setModel] = useState('qwen')
  const [mode, setMode] = useState<ChatMode>('chat')
  const [size, setSize] = useState('16:9')
  const [stream, setStream] = useState(true)
  const [input, setInput] = useState('')
  const [refImageUrl, setRefImageUrl] = useState('')
  const [uploadedImage, setUploadedImage] = useState<string | null>(null) // data: URL from file upload
  const fileInputRef = useRef<HTMLInputElement>(null)
  const [messages, setMessages] = useState<Message[]>([])
  const [isLoading, setIsLoading] = useState(false)
  const [copiedId, setCopiedId] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [connectionOk, setConnectionOk] = useState<boolean | null>(null)

  const messagesEndRef = useRef<HTMLDivElement>(null)
  const abortRef = useRef<AbortController | null>(null)

  const checkConnection = useCallback(async () => {
    try {
      const res = await fetch(`${baseUrl}/health`, { signal: AbortSignal.timeout(3000) })
      setConnectionOk(res.ok)
    } catch {
      setConnectionOk(false)
    }
  }, [baseUrl])

  useEffect(() => {
    checkConnection()
  }, [checkConnection])

  useEffect(() => {
    messagesEndRef.current?.scrollIntoView({ behavior: 'smooth' })
  }, [messages])

  const addMessage = (msg: Omit<Message, 'id' | 'timestamp'>) => {
    const id = crypto.randomUUID()
    setMessages((prev) => [...prev, { ...msg, id, timestamp: Date.now() }])
    return id
  }

  const updateMessage = (id: string, updates: Partial<Message>) => {
    setMessages((prev) =>
      prev.map((m) => (m.id === id ? { ...m, ...updates } : m)),
    )
  }

  const buildMessages = (userContent: string | Array<{ type: string; text?: string; image_url?: { url: string } }>) => {
    const msgs: Array<{ role: string; content: string | Array<{ type: string; text?: string; image_url?: { url: string } }> }> = []
    const recent = messages.slice(-6)
    for (const m of recent) {
      if (m.role === 'user') {
        msgs.push({ role: 'user', content: m.content })
      } else if (m.role === 'assistant' && m.content) {
        msgs.push({ role: 'assistant', content: m.content })
      }
    }
    msgs.push({ role: 'user', content: userContent })
    return msgs
  }

  const handleSend = async () => {
    const text = input.trim()
    if (!text || isLoading) return

    setError(null)

    // Build reference image URL from either file upload or URL input
    const refUrl = uploadedImage || refImageUrl.trim()

    let userContent: string | Array<{ type: string; text?: string; image_url?: { url: string } }>
    if (refUrl && (mode === 'image' || mode === 'video')) {
      userContent = [
        { type: 'text', text },
        { type: 'image_url', image_url: { url: refUrl } },
      ]
    } else {
      userContent = text
    }

    const displayRef = uploadedImage ? '[上传图片]' : refUrl ? `[参考图: ${refUrl}]` : ''
    addMessage({
      role: 'user',
      content: displayRef ? `${text}\n${displayRef}` : text,
    })

    setInput('')
    setIsLoading(true)

    const assistantMsgId = addMessage({
      role: 'assistant',
      content: '',
    })

    abortRef.current = new AbortController()

    try {
      const body: Record<string, unknown> = {
        model,
        messages: buildMessages(userContent),
        stream: mode === 'video' ? false : stream,
      }
      if (size && (mode === 'image' || mode === 'video')) {
        body.size = size
      }

      const headers: Record<string, string> = { 'Content-Type': 'application/json' }
      if (apiKey.trim()) {
        headers['Authorization'] = `Bearer ${apiKey.trim()}`
      }

      const res = await fetch(`${baseUrl}/v1/chat/completions`, {
        method: 'POST',
        headers,
        body: JSON.stringify(body),
        signal: abortRef.current.signal,
      })

      if (!res.ok) {
        const errText = await res.text()
        let errMsg = `HTTP ${res.status}`
        try {
          const errJson = JSON.parse(errText)
          errMsg = errJson.error?.message || errJson.message || errMsg
        } catch {
          errMsg = errText || errMsg
        }
        throw new Error(errMsg)
      }

      const contentType = res.headers.get('content-type') || ''

      if (contentType.includes('text/event-stream') || (stream && mode !== 'video')) {
        await handleStream(res, assistantMsgId)
      } else {
        const data = await res.json()
        const choice = data.choices?.[0]
        const msg = choice?.message || choice?.delta || {}
        const content = msg.content || ''
        const reasoning = msg.reasoning_content || ''
        updateMessage(assistantMsgId, {
          content,
          reasoning,
          mediaUrl: detectMediaUrl(content),
          mediaType: detectMediaType(content),
        })
      }
    } catch (err: unknown) {
      if (err instanceof Error && err.name === 'AbortError') {
        updateMessage(assistantMsgId, { content: '[已取消]' })
      } else {
        const errMsg = err instanceof Error ? err.message : String(err)
        setError(errMsg)
        updateMessage(assistantMsgId, { content: `[错误] ${errMsg}` })
      }
    } finally {
      setIsLoading(false)
      abortRef.current = null
    }
  }

  const handleStream = async (res: Response, msgId: string) => {
    const reader = res.body?.getReader()
    if (!reader) {
      updateMessage(msgId, { content: '[无响应体]' })
      return
    }

    const decoder = new TextDecoder()
    let content = ''
    let reasoning = ''
    let buffer = ''

    while (true) {
      const { done, value } = await reader.read()
      if (done) break

      buffer += decoder.decode(value, { stream: true })
      const lines = buffer.split('\n')
      buffer = lines.pop() || ''

      for (const line of lines) {
        const trimmed = line.trim()
        if (!trimmed.startsWith('data:')) continue
        const data = trimmed.slice(5).trim()
        if (!data || data === '[DONE]') continue

        try {
          const parsed = JSON.parse(data)
          const choice = parsed.choices?.[0]
          const delta = choice?.delta || {}

          if (delta.reasoning_content) reasoning += delta.reasoning_content
          if (delta.content) content += delta.content

          updateMessage(msgId, {
            content,
            reasoning,
            mediaUrl: detectMediaUrl(content),
            mediaType: detectMediaType(content),
          })
        } catch {
          // skip malformed JSON
        }
      }
    }
  }

  const detectMediaUrl = (text: string): string | undefined => {
    const match = text.match(/https?:\/\/\S+\.(?:png|jpg|jpeg|gif|webp|mp4|mov|avi|webm)\S*/i)
    return match ? match[0] : undefined
  }

  const detectMediaType = (text: string): 'image' | 'video' | undefined => {
    const url = detectMediaUrl(text)
    if (!url) return undefined
    return /\.(mp4|mov|avi|webm)/i.test(url) ? 'video' : 'image'
  }

  const handleCancel = () => {
    abortRef.current?.abort()
  }

  const handleClear = () => {
    setMessages([])
    setError(null)
    clearUploadedImage()
  }

  const handleKeyDown = (e: React.KeyboardEvent) => {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault()
      handleSend()
    }
  }

  const copyUrl = async (url: string, id: string) => {
    try {
      await navigator.clipboard.writeText(url)
      setCopiedId(id)
      setTimeout(() => setCopiedId(null), 2000)
    } catch {
      // ignore
    }
  }

  const handleFileUpload = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0]
    if (!file) return
    if (!file.type.startsWith('image/')) {
      setError('请选择图片文件')
      return
    }
    const reader = new FileReader()
    reader.onload = () => {
      setUploadedImage(reader.result as string)
    }
    reader.readAsDataURL(file)
  }

  const clearUploadedImage = () => {
    setUploadedImage(null)
    if (fileInputRef.current) fileInputRef.current.value = ''
  }

  const applyPreset = (preset: Preset) => {
    setModel(preset.model)
    setMode(preset.mode)
    if (preset.size) setSize(preset.size)
    if (preset.label !== '生图 + 参考') {
      setRefImageUrl('')
      clearUploadedImage()
    }
    setStream(preset.mode !== 'video')
  }

  return (
    <div className="flex gap-4 h-[calc(100vh-7rem)]">
      {/* Left: Chat area */}
      <div className="flex flex-1 flex-col gap-3 min-w-0">
        <Card className="flex-1 flex flex-col min-h-0">
          <CardHeader className="py-2 px-4 flex flex-row items-center justify-between space-y-0">
            <CardTitle className="text-sm font-medium">测试聊天</CardTitle>
            <div className="flex items-center gap-2">
              {connectionOk === true && (
                <Badge variant="outline" className="text-green-600 border-green-600 gap-1">
                  <Wifi className="h-3 w-3" />
                  已连接
                </Badge>
              )}
              {connectionOk === false && (
                <Badge variant="outline" className="text-red-600 border-red-600 gap-1">
                  <WifiOff className="h-3 w-3" />
                  未连接
                </Badge>
              )}
              <Button variant="ghost" size="icon" onClick={handleClear} disabled={isLoading} title="清空">
                <Trash2 className="h-4 w-4" />
              </Button>
            </div>
          </CardHeader>
          <CardContent className="flex-1 min-h-0 p-0">
            <ScrollArea className="h-full px-4">
              {messages.length === 0 && (
                <div className="flex flex-col items-center justify-center h-full text-muted-foreground gap-2 py-12">
                  <MessageSquare className="h-8 w-8 opacity-30" />
                  <p className="text-sm">输入消息开始测试</p>
                </div>
              )}
              <div className="space-y-3 py-4">
                {messages.map((msg) => (
                  <div key={msg.id} className={cn('flex', msg.role === 'user' ? 'justify-end' : 'justify-start')}>
                    <div className={cn(
                      'max-w-[80%] rounded-lg px-3 py-2 text-sm',
                      msg.role === 'user'
                        ? 'bg-primary text-primary-foreground'
                        : msg.content.startsWith('[错误]')
                          ? 'bg-red-100 text-red-800 dark:bg-red-900/30 dark:text-red-400'
                          : msg.content === '[已取消]'
                            ? 'bg-muted text-muted-foreground italic'
                            : 'bg-muted',
                    )}>
                      {msg.reasoning && (
                        <details className="mb-1">
                          <summary className="text-xs text-muted-foreground cursor-pointer">
                            思考过程...
                          </summary>
                          <p className="text-xs text-muted-foreground mt-1 whitespace-pre-wrap border-l-2 border-muted-foreground/30 pl-2">
                            {msg.reasoning}
                          </p>
                        </details>
                      )}
                      {msg.content && (
                        <p className="whitespace-pre-wrap break-words">{msg.content}</p>
                      )}
                      {msg.mediaUrl && msg.mediaType === 'image' && (
                        <div className="mt-2">
                          <img src={msg.mediaUrl} alt="生成结果" className="max-w-full rounded-md max-h-80 object-contain" />
                          <Button
                            variant="ghost" size="sm" className="mt-1 h-6 text-xs"
                            onClick={() => copyUrl(msg.mediaUrl!, msg.id)}
                          >
                            {copiedId === msg.id ? <Check className="h-3 w-3 mr-1" /> : <Copy className="h-3 w-3 mr-1" />}
                            {copiedId === msg.id ? '已复制' : '复制链接'}
                          </Button>
                        </div>
                      )}
                      {msg.mediaUrl && msg.mediaType === 'video' && (
                        <div className="mt-2">
                          <video controls className="max-w-full rounded-md max-h-80">
                            <source src={msg.mediaUrl} />
                          </video>
                          <Button
                            variant="ghost" size="sm" className="mt-1 h-6 text-xs"
                            onClick={() => copyUrl(msg.mediaUrl!, msg.id)}
                          >
                            {copiedId === msg.id ? <Check className="h-3 w-3 mr-1" /> : <Copy className="h-3 w-3 mr-1" />}
                            {copiedId === msg.id ? '已复制' : '复制链接'}
                          </Button>
                        </div>
                      )}
                      {isLoading && msg.id === messages[messages.length - 1]?.id && msg.role === 'assistant' && !msg.content && (
                        <div className="flex items-center gap-2">
                          <Loader2 className="h-4 w-4 animate-spin" />
                          <span className="text-xs text-muted-foreground">
                            {mode === 'video' ? '视频生成中，请等待...' : '生成中...'}
                          </span>
                        </div>
                      )}
                    </div>
                  </div>
                ))}
                <div ref={messagesEndRef} />
              </div>
            </ScrollArea>
          </CardContent>
        </Card>

        {error && (
          <div className="rounded-md bg-red-50 dark:bg-red-900/20 border border-red-200 dark:border-red-800 px-3 py-2 text-sm text-red-600 dark:text-red-400">
            {error}
          </div>
        )}

        <div className="flex gap-2 items-end">
          <Textarea
            value={input}
            onChange={(e) => setInput(e.target.value)}
            onKeyDown={handleKeyDown}
            placeholder="输入消息... (Enter 发送, Shift+Enter 换行)"
            className="min-h-[60px] max-h-[120px] resize-none"
            disabled={isLoading}
            rows={2}
          />
          <div className="flex flex-col gap-1">
            {isLoading ? (
              <Button variant="destructive" size="icon" onClick={handleCancel} title="取消">
                <Trash2 className="h-4 w-4" />
              </Button>
            ) : (
              <Button size="icon" onClick={handleSend} disabled={!input.trim()} title="发送">
                <Send className="h-4 w-4" />
              </Button>
            )}
          </div>
        </div>
      </div>

      {/* Right: Settings sidebar */}
      <div className="w-72 flex flex-col gap-3 shrink-0">
        <Card>
          <CardHeader className="py-2 px-4">
            <CardTitle className="text-sm font-medium">连接配置</CardTitle>
          </CardHeader>
          <CardContent className="px-4 pb-4 pt-0 space-y-3">
            <div className="space-y-1">
              <Label className="text-xs">代理地址</Label>
              <Input
                value={baseUrl}
                onChange={(e) => setBaseUrl(e.target.value)}
                className="h-8 text-xs font-mono"
                placeholder="http://127.0.0.1:8080"
              />
            </div>
            <div className="space-y-1">
              <Label className="text-xs">API Key (可选)</Label>
              <Input
                value={apiKey}
                onChange={(e) => setApiKey(e.target.value)}
                className="h-8 text-xs font-mono"
                placeholder="sk-..."
                type="password"
              />
            </div>
            <Button variant="outline" size="sm" className="w-full" onClick={checkConnection}>
              {connectionOk === true ? <Wifi className="h-3 w-3 mr-1 text-green-600" /> : <WifiOff className="h-3 w-3 mr-1" />}
              测试连接
            </Button>
          </CardContent>
        </Card>

        <Card>
          <CardHeader className="py-2 px-4">
            <CardTitle className="text-sm font-medium">快捷预设</CardTitle>
          </CardHeader>
          <CardContent className="px-4 pb-4 pt-0">
            <div className="flex flex-wrap gap-1.5">
              {PRESETS.map((preset) => (
                <Badge
                  key={preset.label}
                  variant={model === preset.model && mode === preset.mode ? 'default' : 'outline'}
                  className="cursor-pointer hover:opacity-80"
                  onClick={() => applyPreset(preset)}
                >
                  {preset.mode === 'image' ? <Image className="h-3 w-3 mr-1" /> : preset.mode === 'video' ? <Video className="h-3 w-3 mr-1" /> : <MessageSquare className="h-3 w-3 mr-1" />}
                  {preset.label}
                </Badge>
              ))}
            </div>
          </CardContent>
        </Card>

        <Card>
          <CardHeader className="py-2 px-4">
            <CardTitle className="text-sm font-medium">模型配置</CardTitle>
          </CardHeader>
          <CardContent className="px-4 pb-4 pt-0 space-y-3">
            <div className="space-y-1">
              <Label className="text-xs">模型</Label>
              <Input
                value={model}
                onChange={(e) => {
                  setModel(e.target.value)
                  const lower = e.target.value.toLowerCase()
                  if (lower.includes('image') || lower.includes('t2i')) setMode('image')
                  else if (lower.includes('video') || lower.includes('t2v')) setMode('video')
                  else setMode('chat')
                }}
                className="h-8 text-xs"
              />
            </div>

            <div className="space-y-1">
              <Label className="text-xs">模式</Label>
              <Select value={mode} onValueChange={(v) => { setMode(v as ChatMode); if (v === 'video') setStream(false) }}>
                <SelectTrigger className="h-8 text-xs">
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem value="chat">
                    <span className="flex items-center gap-1"><MessageSquare className="h-3 w-3" /> 对话</span>
                  </SelectItem>
                  <SelectItem value="image">
                    <span className="flex items-center gap-1"><Image className="h-3 w-3" /> 生图</span>
                  </SelectItem>
                  <SelectItem value="video">
                    <span className="flex items-center gap-1"><Video className="h-3 w-3" /> 生视频</span>
                  </SelectItem>
                </SelectContent>
              </Select>
            </div>

            {(mode === 'image' || mode === 'video') && (
              <div className="space-y-1">
                <Label className="text-xs">尺寸 / 宽高比</Label>
                <Select value={size} onValueChange={setSize}>
                  <SelectTrigger className="h-8 text-xs">
                    <SelectValue />
                  </SelectTrigger>
                  <SelectContent>
                    {SIZE_OPTIONS.map((s) => (
                      <SelectItem key={s} value={s}>{s}</SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              </div>
            )}

            <div className="flex items-center justify-between">
              <Label className="text-xs">流式输出</Label>
              <Switch
                checked={stream}
                onCheckedChange={setStream}
                disabled={mode === 'video'}
              />
            </div>
          </CardContent>
        </Card>

        {(mode === 'image' || mode === 'video') && (
          <Card>
            <CardHeader className="py-2 px-4">
              <CardTitle className="text-sm font-medium">参考图</CardTitle>
            </CardHeader>
            <CardContent className="px-4 pb-4 pt-0 space-y-2">
              {/* File upload */}
              <input
                ref={fileInputRef}
                type="file"
                accept="image/*"
                onChange={handleFileUpload}
                className="hidden"
              />
              {uploadedImage ? (
                <div className="relative">
                  <img
                    src={uploadedImage}
                    alt="上传的参考图"
                    className="max-w-full rounded-md max-h-32 object-contain border"
                  />
                  <Button
                    variant="ghost"
                    size="icon"
                    className="absolute top-1 right-1 h-6 w-6 bg-background/80 hover:bg-background"
                    onClick={clearUploadedImage}
                  >
                    <X className="h-3 w-3" />
                  </Button>
                </div>
              ) : (
                <Button
                  variant="outline"
                  size="sm"
                  className="w-full"
                  onClick={() => fileInputRef.current?.click()}
                >
                  <Upload className="h-3 w-3 mr-1" />
                  上传图片
                </Button>
              )}
              {/* URL input */}
              <div className="space-y-1">
                <Label className="text-xs text-muted-foreground">或输入图片 URL</Label>
                <Input
                  value={refImageUrl}
                  onChange={(e) => setRefImageUrl(e.target.value)}
                  className="h-8 text-xs font-mono"
                  placeholder="https://example.com/image.png"
                />
              </div>
              {refImageUrl.trim() && (
                <img
                  src={refImageUrl.trim()}
                  alt="参考图"
                  className="max-w-full rounded-md max-h-32 object-contain border"
                  onError={(e) => { (e.target as HTMLImageElement).style.display = 'none' }}
                />
              )}
              <p className="text-xs text-muted-foreground">
                图生图/图生视频时上传或输入参考图URL
              </p>
            </CardContent>
          </Card>
        )}
      </div>
    </div>
  )
}
