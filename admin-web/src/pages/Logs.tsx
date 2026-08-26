import { useEffect, useRef, useState } from 'react'
import { RefreshCw, Search, CheckCircle, XCircle, Zap, Copy, Image, Video, MessageSquare, Trash2, X } from 'lucide-react'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Badge } from '@/components/ui/badge'
import { Skeleton } from '@/components/ui/skeleton'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { Dialog, DialogContent, DialogHeader, DialogTitle, DialogFooter } from '@/components/ui/dialog'
import { api } from '@/api'
import type { RequestLog, PagedResult } from '@/types'

const PAGE_SIZE = 20

function useToast() {
  const [msg, setMsg] = useState<{ text: string; ok: boolean } | null>(null)
  const toast = (text: string, ok = true) => { setMsg({ text, ok }); setTimeout(() => setMsg(null), 3000) }
  return { msg, toast }
}

export function Logs() {
  const [result, setResult] = useState<PagedResult<RequestLog> | null>(null)
  const [loading, setLoading] = useState(true)
  const [page, setPage] = useState(0)
  const [searchInput, setSearchInput] = useState('')
  const [search, setSearch] = useState('')
  const [statusFilter, setStatusFilter] = useState<string | undefined>(undefined)
  const [typeFilter, setTypeFilter] = useState<string | undefined>(undefined)
  const [providerFilter, setProviderFilter] = useState('')
  const [startTime, setStartTime] = useState(() => {
    const d = new Date()
    d.setDate(d.getDate() - 7)
    return d.toISOString().slice(0, 10)
  })
  const [endTime, setEndTime] = useState('')
  const [selectedIds, setSelectedIds] = useState<Set<string>>(new Set())
  const [deleteDialogOpen, setDeleteDialogOpen] = useState(false)
  const [deleteMode, setDeleteMode] = useState<'selected' | 'days' | 'all'>('selected')
  const [deleteDays, setDeleteDays] = useState(7)
  const { msg, toast } = useToast()
  const [detailCache, setDetailCache] = useState<Map<string, string>>(new Map())
  const fetchedDetailIds = useRef<Set<string>>(new Set())

  async function load() {
    setLoading(true)
    try {
      const data = await api.logs({
        page,
        size: PAGE_SIZE,
        search: search || undefined,
        status: statusFilter || undefined,
        requestType: typeFilter || undefined,
        providerId: providerFilter || undefined,
        startTime: startTime ? new Date(startTime).toISOString() : undefined,
        endTime: endTime ? new Date(endTime + 'T23:59:59').toISOString() : undefined,
      })
      setResult(data)
    } catch {
      toast('加载失败', false)
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => { load() }, [page, search, statusFilter, typeFilter, providerFilter, startTime, endTime])

  // Fetch detail (responseBody) for image/video logs to extract media URLs
  useEffect(() => {
    const logs = result?.content ?? []
    logs.filter(l => (l.requestType === 'image' || l.requestType === 'video') && !fetchedDetailIds.current.has(l.id))
      .forEach(l => {
        fetchedDetailIds.current.add(l.id)
        api.getLogDetail(l.id).then(detail => {
          setDetailCache(prev => {
            const next = new Map(prev)
            next.set(l.id, detail.responseBody || '')
            return next
          })
        }).catch(() => {})
      })
  }, [result])

  function handleSearch(e: React.FormEvent) {
    e.preventDefault()
    setPage(0)
    setSearch(searchInput)
  }

  function clearSearch() {
    setSearchInput('')
    setSearch('')
    setPage(0)
  }

  function handleFilterChange(filter: string, value: string) {
    setPage(0)
    switch (filter) {
      case 'status': setStatusFilter(value === 'all' ? undefined : value); break
      case 'type': setTypeFilter(value === 'all' ? undefined : value); break
    }
  }

  function clearFilters() {
    setPage(0)
    setSearchInput('')
    setSearch('')
    setStatusFilter(undefined)
    setTypeFilter(undefined)
    setProviderFilter('')
    setStartTime('')
    setEndTime('')
  }

  function toggleSelect(id: string) {
    setSelectedIds((prev) => {
      const next = new Set(prev)
      if (next.has(id)) next.delete(id)
      else next.add(id)
      return next
    })
  }

  function toggleSelectAll() {
    if (!result) return
    const allIds = result.content.map((l) => l.id)
    setSelectedIds((prev) => prev.size === allIds.length && allIds.every((id) => prev.has(id)) ? new Set() : new Set(allIds))
  }

  // Reset selection on page/filter change
  useEffect(() => { setSelectedIds(new Set()) }, [page, search, statusFilter, typeFilter, providerFilter, startTime, endTime])

  async function executeDelete() {
    try {
      if (deleteMode === 'selected') {
        await api.deleteLogsByIds([...selectedIds])
        setSelectedIds(new Set())
      } else if (deleteMode === 'days') {
        const ts = new Date(Date.now() - deleteDays * 86400000).toISOString()
        await api.deleteLogsBefore(ts)
      } else if (deleteMode === 'all') {
        await api.deleteAllLogs()
      }
      toast('删除成功')
      setDeleteDialogOpen(false)
      setPage(0)
      load()
    } catch {
      toast('删除失败', false)
    }
  }

  function extractMediaUrls(log: RequestLog): string[] {
    const responseBody = log.responseBody || detailCache.get(log.id)
    if (!responseBody || (log.requestType !== 'image' && log.requestType !== 'video')) return []
    try {
      const parsed = JSON.parse(responseBody)
      const content = parsed?.choices?.[0]?.message?.content
      if (!content || typeof content !== 'string') return []
      const urls = content.match(/https?:\/\/[^\s)\]"']+/g)
      return urls ? urls.map((u: string) => u.replace(/[.,;!?]+$/, '')) : []
    } catch {
      return []
    }
  }

  const logs = result?.content ?? []
  const totalPages = result?.totalPages ?? 0
  const totalElements = result?.totalElements ?? 0
  const allSelected = logs.length > 0 && logs.every((l) => selectedIds.has(l.id))
  const someSelected = selectedIds.size > 0

  return (
    <div className="space-y-4">
      {msg && (
        <div className={`fixed top-4 right-4 z-50 px-4 py-2 rounded-md text-sm ${msg.ok ? 'bg-green-100 text-green-800' : 'bg-red-100 text-red-800'}`}>
          {msg.text}
        </div>
      )}

      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-bold">请求日志</h1>
          <p className="text-muted-foreground text-sm">查看所有代理请求的详细记录</p>
        </div>
        <Button variant="outline" size="sm" onClick={() => { load() }} disabled={loading}>
          <RefreshCw className={`h-4 w-4 mr-2 ${loading ? 'animate-spin' : ''}`} />
          刷新
        </Button>
      </div>

      {/* Filter bar row 1: search */}
      <div className="flex gap-3 flex-wrap items-center">
        <form onSubmit={handleSearch} className="flex gap-2">
          <div className="relative w-64">
            <Search className="absolute left-3 top-1/2 -translate-y-1/2 h-4 w-4 text-muted-foreground" />
            <Input
              className="pl-9"
              placeholder="搜索模型、提供商、状态..."
              value={searchInput}
              onChange={(e) => setSearchInput(e.target.value)}
            />
          </div>
          <Button type="submit" variant="outline" size="sm">搜索</Button>
          {(searchInput || search) && (
            <Button type="button" variant="ghost" size="sm" onClick={clearSearch}>
              <X className="h-4 w-4 mr-1" />清除
            </Button>
          )}
        </form>
        <span className="text-sm text-muted-foreground">共 {totalElements} 条</span>
      </div>

      {/* Filter bar row 2: dropdowns + date + clear */}
      <div className="flex gap-3 flex-wrap items-center">
        <Select value={statusFilter ?? 'all'} onValueChange={(v) => handleFilterChange('status', v)}>
          <SelectTrigger className="w-28">
            <SelectValue placeholder="状态" />
          </SelectTrigger>
          <SelectContent>
            <SelectItem value="all">全部状态</SelectItem>
            <SelectItem value="success">成功</SelectItem>
            <SelectItem value="failed">失败</SelectItem>
          </SelectContent>
        </Select>

        <Select value={typeFilter ?? 'all'} onValueChange={(v) => handleFilterChange('type', v)}>
          <SelectTrigger className="w-28">
            <SelectValue placeholder="类型" />
          </SelectTrigger>
          <SelectContent>
            <SelectItem value="all">全部类型</SelectItem>
            <SelectItem value="chat">对话</SelectItem>
            <SelectItem value="image">图片</SelectItem>
            <SelectItem value="video">视频</SelectItem>
          </SelectContent>
        </Select>

        <Input
          className="w-32"
          placeholder="提供商ID"
          value={providerFilter}
          onChange={(e) => { setProviderFilter(e.target.value); setPage(0) }}
        />

        <Input
          type="date"
          className="w-36"
          value={startTime}
          onChange={(e) => { setStartTime(e.target.value); setPage(0) }}
          placeholder="起始日期"
        />
        <span className="text-muted-foreground text-xs">至</span>
        <Input
          type="date"
          className="w-36"
          value={endTime}
          onChange={(e) => { setEndTime(e.target.value); setPage(0) }}
          placeholder="结束日期"
        />

        {(statusFilter || typeFilter || providerFilter || startTime || endTime) && (
          <Button variant="ghost" size="sm" onClick={clearFilters}>
            <X className="h-4 w-4 mr-1" />清除筛选
          </Button>
        )}
      </div>

      {/* Bulk actions */}
      {someSelected && (
        <div className="flex items-center gap-3 bg-muted/30 px-4 py-2 rounded-md">
          <span className="text-sm">{selectedIds.size} 条已选</span>
          <Button variant="destructive" size="sm" onClick={() => { setDeleteMode('selected'); setDeleteDialogOpen(true) }}>
            <Trash2 className="h-4 w-4 mr-1" />删除选中
          </Button>
        </div>
      )}

      {/* Cleanup actions */}
      <div className="flex gap-2 flex-wrap">
        <Button variant="outline" size="sm" onClick={() => { setDeleteMode('days'); setDeleteDays(7); setDeleteDialogOpen(true) }}>
          <Trash2 className="h-4 w-4 mr-1" />删除 7 天前
        </Button>
        <Button variant="outline" size="sm" onClick={() => { setDeleteMode('days'); setDeleteDays(30); setDeleteDialogOpen(true) }}>
          <Trash2 className="h-4 w-4 mr-1" />删除 30 天前
        </Button>
        <Button variant="outline" size="sm" onClick={() => { setDeleteMode('all'); setDeleteDialogOpen(true) }}>
          <Trash2 className="h-4 w-4 mr-1 text-destructive" />删除全部
        </Button>
      </div>

      {/* Confirmation dialog */}
      <Dialog open={deleteDialogOpen} onOpenChange={setDeleteDialogOpen}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>确认删除</DialogTitle>
          </DialogHeader>
          <p className="text-sm text-muted-foreground">
            {deleteMode === 'selected' && `确定要删除选中的 ${selectedIds.size} 条日志吗？此操作不可撤销。`}
            {deleteMode === 'days' && `确定要删除 ${deleteDays} 天前的所有日志吗？此操作不可撤销。`}
            {deleteMode === 'all' && '确定要删除全部日志吗？此操作不可撤销。'}
          </p>
          <DialogFooter>
            <Button variant="outline" onClick={() => setDeleteDialogOpen(false)}>取消</Button>
            <Button variant="destructive" onClick={executeDelete}>确认删除</Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      {/* Log table */}
      <Card>
        <CardHeader className="pb-2">
          <CardTitle className="text-base">日志列表</CardTitle>
        </CardHeader>
        <CardContent className="p-0">
          {loading ? (
            <div className="p-4 space-y-2">
              {Array.from({ length: 5 }).map((_, i) => <Skeleton key={i} className="h-10" />)}
            </div>
          ) : logs.length === 0 ? (
            <div className="p-8 text-center text-sm text-muted-foreground">暂无日志记录</div>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full text-sm">
                <thead className="bg-muted/40">
                  <tr>
                    <th className="w-8 px-3 py-2.5">
                      <input type="checkbox" checked={allSelected} onChange={toggleSelectAll} className="h-4 w-4" />
                    </th>
                    <th className="text-left px-4 py-2.5 font-medium text-muted-foreground">时间</th>
                    <th className="text-left px-4 py-2.5 font-medium text-muted-foreground">状态</th>
                    <th className="text-left px-4 py-2.5 font-medium text-muted-foreground">模型</th>
                    <th className="text-left px-4 py-2.5 font-medium text-muted-foreground">提供商</th>
                    <th className="text-right px-4 py-2.5 font-medium text-muted-foreground">延迟</th>
                    <th className="text-left px-4 py-2.5 font-medium text-muted-foreground">流式</th>
                    <th className="text-left px-4 py-2.5 font-medium text-muted-foreground">错误</th>
                    <th className="text-left px-4 py-2.5 font-medium text-muted-foreground">账号</th>
                    <th className="text-left px-4 py-2.5 font-medium text-muted-foreground">类型</th>
                    <th className="text-left px-4 py-2.5 font-medium text-muted-foreground">媒体</th>
                  </tr>
                </thead>
                <tbody className="divide-y">
                  {logs.map((log) => (
                    <tr key={log.id} className="hover:bg-muted/20 transition-colors">
                      <td className="px-3 py-2.5">
                        <input type="checkbox" checked={selectedIds.has(log.id)} onChange={() => toggleSelect(log.id)} className="h-4 w-4" />
                      </td>
                      <td className="px-4 py-2.5 text-xs text-muted-foreground whitespace-nowrap">
                        {new Date(log.timestamp).toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit' })}
                      </td>
                      <td className="px-4 py-2.5">
                        {log.status === 'success' ? (
                          <Badge variant="default" className="bg-green-100 text-green-700 hover:bg-green-100">
                            <CheckCircle className="h-3 w-3 mr-1" />成功
                          </Badge>
                        ) : (
                          <Badge variant="destructive" className="bg-red-100 text-red-700 hover:bg-red-100">
                            <XCircle className="h-3 w-3 mr-1" />失败
                          </Badge>
                        )}
                      </td>
                      <td className="px-4 py-2.5 font-mono text-xs max-w-[140px] truncate" title={log.model}>
                        {log.actualModel || log.model || '-'}
                      </td>
                      <td className="px-4 py-2.5 text-xs max-w-[100px] truncate text-muted-foreground" title={log.providerId}>
                        {log.providerId || '-'}
                      </td>
                      <td className="px-4 py-2.5 text-right text-xs">
                        <span className="flex items-center justify-end gap-1">
                          <Zap className="h-3 w-3 text-muted-foreground" />
                          {log.latency}ms
                        </span>
                      </td>
                      <td className="px-4 py-2.5 text-xs">
                        {log.streamRequest ? <Badge variant="outline" className="text-xs">流式</Badge> : '-'}
                      </td>
                      <td className="px-4 py-2.5 text-xs text-destructive max-w-[200px] truncate" title={log.errorMessage}>
                        {log.errorMessage || '-'}
                      </td>
                      <td className="px-4 py-2.5 text-xs max-w-[120px] truncate" title={log.accountName || log.accountId || '-'}>
                        {log.accountName || log.accountId || '-'}
                      </td>
                      <td className="px-4 py-2.5">
                        {log.requestType === 'image' ? (
                          <Badge variant="outline" className="bg-purple-100 text-purple-700 hover:bg-purple-100 text-xs"><Image className="h-3 w-3 mr-1" />图片</Badge>
                        ) : log.requestType === 'video' ? (
                          <Badge variant="outline" className="bg-orange-100 text-orange-700 hover:bg-orange-100 text-xs"><Video className="h-3 w-3 mr-1" />视频</Badge>
                        ) : (
                          <Badge variant="outline" className="bg-blue-100 text-blue-700 hover:bg-blue-100 text-xs"><MessageSquare className="h-3 w-3 mr-1" />对话</Badge>
                        )}
                      </td>
                      <td className="px-4 py-2.5">
                        {(() => {
                          const urls = extractMediaUrls(log)
                          return urls.length > 0 ? (
                            <div className="flex flex-wrap gap-1">
                              {urls.map((url, i) => (
                                <span key={i} className="inline-flex items-center gap-1">
                                  <a href={url} target="_blank" rel="noopener noreferrer" className="text-blue-600 hover:text-blue-800 underline text-xs max-w-[120px] truncate inline-block" title={url}>{log.requestType === 'video' ? `视频${i + 1}` : `图片${i + 1}`}</a>
                                  <button onClick={() => navigator.clipboard.writeText(url)} className="text-muted-foreground hover:text-foreground" title="复制链接"><Copy className="h-3 w-3" /></button>
                                </span>
                              ))}
                            </div>
                          ) : (<span className="text-xs text-muted-foreground">-</span>)
                        })()}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </CardContent>
      </Card>

      {/* Pagination */}
      {totalPages > 1 && (
        <div className="flex items-center justify-between text-sm">
          <span className="text-muted-foreground">第 {page + 1} / {totalPages} 页</span>
          <div className="flex gap-2">
            <Button variant="outline" size="sm" onClick={() => setPage((p) => Math.max(0, p - 1))} disabled={page === 0 || loading}>上一页</Button>
            <Button variant="outline" size="sm" onClick={() => setPage((p) => Math.min(totalPages - 1, p + 1))} disabled={page >= totalPages - 1 || loading}>下一页</Button>
          </div>
        </div>
      )}
    </div>
  )
}
