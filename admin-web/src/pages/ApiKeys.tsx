import { useEffect, useMemo, useState } from 'react'
import { Plus, Trash2, Copy, Eye, EyeOff, RefreshCw, Settings } from 'lucide-react'
import { Card, CardContent, CardHeader, CardTitle, CardDescription } from '@/components/ui/card'
import { Button } from '@/components/ui/button'
import { Switch } from '@/components/ui/switch'
import { Label } from '@/components/ui/label'
import { Input } from '@/components/ui/input'
import { Badge } from '@/components/ui/badge'
import { Skeleton } from '@/components/ui/skeleton'
import { Dialog, DialogContent, DialogHeader, DialogTitle, DialogFooter } from '@/components/ui/dialog'
import { Separator } from '@/components/ui/separator'
import { ScrollArea } from '@/components/ui/scroll-area'
import { api } from '@/api'
import type { ApiKey, Provider } from '@/types'

function useToast() {
  const [msg, setMsg] = useState<{ text: string; ok: boolean } | null>(null)
  const toast = (text: string, ok = true) => {
    setMsg({ text, ok })
    setTimeout(() => setMsg(null), 3000)
  }
  return { msg, toast }
}

function isAllModels(models?: string[]) {
  return !models || models.length === 0 || models.some((model) => model.toLowerCase() === 'all')
}

function toggleModel(models: string[], model: string) {
  if (models.includes(model)) {
    return models.filter((item) => item !== model)
  }
  return [...models, model]
}

function providerPermission(providerId: string) {
  return `provider:${providerId}`
}

function isProviderPermission(value: string) {
  return value.startsWith('provider:')
}

export function ApiKeys() {
  const [keys, setKeys] = useState<ApiKey[]>([])
  const [providers, setProviders] = useState<Provider[]>([])
  const [loading, setLoading] = useState(true)
  const [apiKeyEnabled, setApiKeyEnabled] = useState(false)
  const [visibleIds, setVisibleIds] = useState<Set<string>>(new Set())
  const [showCreate, setShowCreate] = useState(false)
  const [newName, setNewName] = useState('')
  const [newDesc, setNewDesc] = useState('')
  const [newAllModels, setNewAllModels] = useState(true)
  const [newAllowedModels, setNewAllowedModels] = useState<string[]>([])
  const [newRpmLimit, setNewRpmLimit] = useState('50')
  const [editingKey, setEditingKey] = useState<ApiKey | null>(null)
  const [editAllModels, setEditAllModels] = useState(true)
  const [editAllowedModels, setEditAllowedModels] = useState<string[]>([])
  const [editRpmLimit, setEditRpmLimit] = useState('50')
  const [savingEdit, setSavingEdit] = useState(false)
  const [creating, setCreating] = useState(false)
  const { msg, toast } = useToast()

  const modelOptions = useMemo(() => {
    const models = providers
      .flatMap((provider) => provider.supportedModels || [])
      .filter((model) => model && model.toLowerCase() !== 'all')
    return Array.from(new Set(models)).sort((a, b) => a.localeCompare(b))
  }, [providers])

  const providerOptions = useMemo(() => providers.filter((provider) => (provider.supportedModels || []).length > 0), [providers])

  async function load() {
    setLoading(true)
    try {
      const [k, cfg, p] = await Promise.all([
        api.apiKeys(),
        api.getConfig('apiKeyEnabled').catch(() => ({ configValue: 'false' })) as Promise<{ configValue?: string }>,
        api.providers().catch(() => []) as Promise<Provider[]>,
      ])
      setKeys(k)
      setApiKeyEnabled((cfg as { configValue?: string }).configValue === 'true')
      setProviders(p)
    } catch {
      // ignore
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => { load() }, [])

  async function toggleGlobal(enabled: boolean) {
    try {
      await api.saveConfig('apiKeyEnabled', String(enabled))
      setApiKeyEnabled(enabled)
      toast(enabled ? 'API 密钥认证已启用' : 'API 密钥认证已禁用')
    } catch {
      toast('操作失败', false)
    }
  }

  async function toggleKey(key: ApiKey) {
    try {
      const updated = await api.updateApiKey(key.id, { enabled: !key.enabled })
      setKeys((prev) => prev.map((k) => (k.id === key.id ? updated : k)))
      toast(`密钥已${updated.enabled ? '启用' : '禁用'}`)
    } catch {
      toast('操作失败', false)
    }
  }

  async function deleteKey(id: string) {
    if (!confirm('确认删除此 API 密钥？')) return
    try {
      await api.deleteApiKey(id)
      setKeys((prev) => prev.filter((k) => k.id !== id))
      toast('密钥已删除')
    } catch {
      toast('删除失败', false)
    }
  }

  async function createKey() {
    if (!newName.trim()) return
    if (!newAllModels && newAllowedModels.length === 0) {
      toast('请至少选择一个允许使用的模型', false)
      return
    }
    setCreating(true)
    try {
      const key = await api.createApiKey(newName.trim(), newDesc.trim() || undefined, newAllModels ? [] : newAllowedModels, parseInt(newRpmLimit) || 50)
      setKeys((prev) => [...prev, key])
      setShowCreate(false)
      setNewName('')
      setNewDesc('')
      setNewAllModels(true)
      setNewAllowedModels([])
      setNewRpmLimit('50')
      toast('API 密钥已创建')
    } catch {
      toast('创建失败', false)
    } finally {
      setCreating(false)
    }
  }

  function openEditKey(key: ApiKey) {
    setEditingKey(key)
    setEditAllModels(isAllModels(key.allowedModels))
    setEditAllowedModels(isAllModels(key.allowedModels) ? [] : [...(key.allowedModels || [])])
    setEditRpmLimit(key.rpmLimit != null ? String(key.rpmLimit) : '50')
  }

  async function saveEdit() {
    if (!editingKey) return
    if (!editAllModels && editAllowedModels.length === 0) {
      toast('请至少选择一个允许使用的模型', false)
      return
    }
    setSavingEdit(true)
    try {
      const updated = await api.updateApiKey(editingKey.id, { allowedModels: editAllModels ? [] : editAllowedModels, rpmLimit: parseInt(editRpmLimit) || 50 })
      setKeys((prev) => prev.map((key) => (key.id === updated.id ? updated : key)))
      setEditingKey(null)
      toast('模型权限已更新')
    } catch {
      toast('保存失败', false)
    } finally {
      setSavingEdit(false)
    }
  }

  function copyKey(value: string) {
    navigator.clipboard.writeText(value).then(() => toast('已复制到剪贴板'))
  }

  function toggleVisible(id: string) {
    setVisibleIds((prev) => {
      const next = new Set(prev)
      if (next.has(id)) next.delete(id); else next.add(id)
      return next
    })
  }

  function maskKey(value: string) {
    if (value.length <= 8) return '****'
    return value.slice(0, 8) + '...' + value.slice(-4)
  }

  function modelSummary(models?: string[]) {
    if (isAllModels(models)) return '全部模型'
    if (!models || models.length === 0) return '全部模型'
    const providerNames = models
      .filter(isProviderPermission)
      .map((value) => providers.find((provider) => provider.id === value.slice('provider:'.length))?.name || value)
    const fixedModels = models.filter((value) => !isProviderPermission(value))
    const parts = [
      ...providerNames.map((name) => `${name} 全部模型`),
      ...fixedModels,
    ]
    if (parts.length <= 3) return parts.join(', ')
    return `${parts.slice(0, 3).join(', ')} 等 ${parts.length} 项权限`
  }

  function renderModelSelector(allModels: boolean, allowedModels: string[], setAllModels: (value: boolean) => void, setAllowedModels: (value: string[]) => void) {
    return (
      <div className="space-y-3">
        <div className="flex items-center justify-between rounded-md border p-3">
          <div>
            <Label className="text-sm">全部模型</Label>
            <p className="text-xs text-muted-foreground">开启后此密钥可使用所有当前和未来模型</p>
          </div>
          <Switch checked={allModels} onCheckedChange={setAllModels} />
        </div>
        {!allModels && (
          <div className="space-y-4">
            <div className="space-y-2">
              <Label>允许使用的模型提供商</Label>
              {providerOptions.length === 0 ? (
                <div className="rounded-md border p-3 text-sm text-muted-foreground">暂无可选模型提供商，请先配置 Provider 模型</div>
              ) : (
                <ScrollArea className="h-40 rounded-md border">
                  <div className="space-y-2 p-3">
                    {providerOptions.map((provider) => {
                      const permission = providerPermission(provider.id)
                      return (
                        <label key={provider.id} className="flex cursor-pointer items-start gap-2 rounded-md px-2 py-1.5 text-sm hover:bg-muted">
                          <input
                            type="checkbox"
                            className="mt-0.5 h-4 w-4"
                            checked={allowedModels.includes(permission)}
                            onChange={() => setAllowedModels(toggleModel(allowedModels, permission))}
                          />
                          <span className="min-w-0">
                            <span className="block font-medium">{provider.name}</span>
                            <span className="block text-xs text-muted-foreground">{provider.supportedModels.length} 个模型，包含后续刷新后的该提供商模型</span>
                          </span>
                        </label>
                      )
                    })}
                  </div>
                </ScrollArea>
              )}
            </div>
            <div className="space-y-2">
              <Label>允许使用的固定模型</Label>
              {modelOptions.length === 0 ? (
                <div className="rounded-md border p-3 text-sm text-muted-foreground">暂无可选模型，请先配置并启用 Provider 模型</div>
              ) : (
                <ScrollArea className="h-52 rounded-md border">
                  <div className="space-y-2 p-3">
                    {modelOptions.map((model) => (
                      <label key={model} className="flex cursor-pointer items-center gap-2 rounded-md px-2 py-1.5 text-sm hover:bg-muted">
                        <input
                          type="checkbox"
                          className="h-4 w-4"
                          checked={allowedModels.includes(model)}
                          onChange={() => setAllowedModels(toggleModel(allowedModels, model))}
                        />
                        <span className="font-mono text-xs">{model}</span>
                      </label>
                    ))}
                  </div>
                </ScrollArea>
              )}
            </div>
          </div>
        )}
      </div>
    )
  }

  return (
    <div className="space-y-6">
      {msg && (
        <div className={`fixed top-4 right-4 z-50 px-4 py-2 rounded-md text-sm text-white shadow-lg ${msg.ok ? 'bg-primary' : 'bg-destructive'}`}>
          {msg.text}
        </div>
      )}

      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-bold">API 密钥</h1>
          <p className="text-muted-foreground text-sm">管理访问密钥和全局认证开关</p>
        </div>
        <Button onClick={() => setShowCreate(true)}>
          <Plus className="h-4 w-4 mr-2" />新建密钥
        </Button>
      </div>

      <Card>
        <CardHeader>
          <CardTitle className="text-base">全局 API 密钥认证</CardTitle>
          <CardDescription>启用后，所有 /v1/* 接口请求必须携带有效的 API 密钥</CardDescription>
        </CardHeader>
        <CardContent>
          <div className="flex items-center gap-3">
            <Switch checked={apiKeyEnabled} onCheckedChange={toggleGlobal} id="global-switch" />
            <Label htmlFor="global-switch">{apiKeyEnabled ? '已启用' : '已禁用'}</Label>
            {apiKeyEnabled && <Badge variant="default">认证开启</Badge>}
          </div>
        </CardContent>
      </Card>

      <Card>
        <CardHeader className="flex flex-row items-center justify-between">
          <div>
            <CardTitle className="text-base">密钥列表</CardTitle>
            <CardDescription>{keys.length} 个密钥</CardDescription>
          </div>
          <Button variant="ghost" size="sm" onClick={load} disabled={loading}>
            <RefreshCw className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} />
          </Button>
        </CardHeader>
        <Separator />
        <CardContent className="p-0">
          {loading ? (
            <div className="p-4 space-y-3">
              {Array.from({ length: 3 }).map((_, i) => <Skeleton key={i} className="h-12" />)}
            </div>
          ) : keys.length === 0 ? (
            <div className="p-8 text-center text-muted-foreground text-sm">
              <p>暂无 API 密钥</p>
              <Button className="mt-4" onClick={() => setShowCreate(true)}>
                <Plus className="h-4 w-4 mr-2" />创建第一个密钥
              </Button>
            </div>
          ) : (
            <div className="divide-y">
              {keys.map((key) => (
                <div key={key.id} className="flex items-center gap-4 px-4 py-3">
                  <div className="flex-1 min-w-0 space-y-0.5">
                    <div className="flex items-center gap-2">
                      <span className="font-medium text-sm truncate">{key.name}</span>
                      <Badge variant={key.enabled ? 'default' : 'secondary'} className="text-xs">
                        {key.enabled ? '启用' : '禁用'}
                      </Badge>
                    </div>
                    <div className="flex items-center gap-1 text-xs text-muted-foreground font-mono">
                      <span>{visibleIds.has(key.id) ? key.keyValue : maskKey(key.keyValue)}</span>
                    </div>
                    <p className="text-xs text-muted-foreground">模型权限：{modelSummary(key.allowedModels)}</p>
                    <div className="flex items-center gap-3 text-xs text-muted-foreground">
                      <span>用量 {key.usageCount} 次</span>
                      {key.rpmLimit != null && key.rpmLimit > 0 && <span>RPM {key.rpmLimit}</span>}
                    </div>
                    {key.description && <p className="text-xs text-muted-foreground">{key.description}</p>}
                  </div>
                  <div className="flex items-center gap-1">
                    <Switch checked={key.enabled} onCheckedChange={() => toggleKey(key)} />
                    <Button variant="ghost" size="icon" className="h-8 w-8" onClick={() => openEditKey(key)}>
                      <Settings className="h-3.5 w-3.5" />
                    </Button>
                    <Button variant="ghost" size="icon" className="h-8 w-8" onClick={() => toggleVisible(key.id)}>
                      {visibleIds.has(key.id) ? <EyeOff className="h-3.5 w-3.5" /> : <Eye className="h-3.5 w-3.5" />}
                    </Button>
                    <Button variant="ghost" size="icon" className="h-8 w-8" onClick={() => copyKey(key.keyValue)}>
                      <Copy className="h-3.5 w-3.5" />
                    </Button>
                    <Button variant="ghost" size="icon" className="h-8 w-8 text-destructive hover:text-destructive" onClick={() => deleteKey(key.id)}>
                      <Trash2 className="h-3.5 w-3.5" />
                    </Button>
                  </div>
                </div>
              ))}
            </div>
          )}
        </CardContent>
      </Card>

      <Dialog open={showCreate} onOpenChange={setShowCreate}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>新建 API 密钥</DialogTitle>
          </DialogHeader>
          <div className="space-y-4 py-2">
            <div className="space-y-2">
              <Label>密钥名称 *</Label>
              <Input placeholder="例如：生产环境密钥" value={newName} onChange={(e) => setNewName(e.target.value)} />
            </div>
            <div className="space-y-2">
              <Label>描述（可选）</Label>
              <Input placeholder="简短说明用途" value={newDesc} onChange={(e) => setNewDesc(e.target.value)} />
            </div>
            <div className="space-y-2">
              <Label>每分钟请求限制 (RPM)</Label>
              <Input type="number" min="1" placeholder="50" value={newRpmLimit} onChange={(e) => setNewRpmLimit(e.target.value)} />
              <p className="text-xs text-muted-foreground">达到限制后该密钥的请求将被拒绝，默认 50</p>
            </div>
            {renderModelSelector(newAllModels, newAllowedModels, setNewAllModels, setNewAllowedModels)}
          </div>
          <DialogFooter>
            <Button variant="outline" onClick={() => setShowCreate(false)}>取消</Button>
            <Button onClick={createKey} disabled={creating || !newName.trim()}>
              {creating ? '创建中...' : '创建'}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      <Dialog open={Boolean(editingKey)} onOpenChange={(open) => { if (!open) setEditingKey(null) }}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>编辑模型权限</DialogTitle>
          </DialogHeader>
          <div className="space-y-4 py-2">
            <div>
              <p className="text-sm font-medium">{editingKey?.name}</p>
              <p className="text-xs text-muted-foreground">设置此 API 密钥允许访问的模型和速率限制</p>
            </div>
            <div className="space-y-2">
              <Label>每分钟请求限制 (RPM)</Label>
              <Input type="number" min="1" placeholder="50" value={editRpmLimit} onChange={(e) => setEditRpmLimit(e.target.value)} />
            </div>
            {renderModelSelector(editAllModels, editAllowedModels, setEditAllModels, setEditAllowedModels)}
          </div>
          <DialogFooter>
            <Button variant="outline" onClick={() => setEditingKey(null)}>取消</Button>
            <Button onClick={saveEdit} disabled={savingEdit}>
              {savingEdit ? '保存中...' : '保存'}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </div>
  )
}
