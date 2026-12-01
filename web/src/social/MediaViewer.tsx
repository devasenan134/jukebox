import { useCallback, useEffect, useRef, useState, type PointerEvent as ReactPointerEvent } from 'react'
import { createPortal } from 'react-dom'
import type { ChatMessage } from '../api/socialTypes'
import { social } from '../api/social'
import { Avatar, useFriendsServerPicture } from './avatars'
import { ForwardDialog } from './ChatTools'
import { me, refreshConversationsSoon } from './social'
import { Icon, IconButton, toast } from '../ui/kit'

// A chat's photos and GIFs full screen, like WhatsApp's (ui/social/MediaGallery.kt): swipe (or ← →) through all of
// them, oldest on the left; pinch, double-tap or scroll to zoom and drag to look around; swipe down (or Esc) to
// close; tap to hide the bars. A strip of thumbnails at the bottom, and Show in chat, Forward and Save at the top.

const PAGE = 60
const ZOOM = 2.5

/** "Today, 14:05", "Yesterday, 09:12" or "28 Nov 2026, 21:40". */
function whenSent(at: number): string {
  const d = new Date(at)
  const time = d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
  const day = new Date(d).setHours(0, 0, 0, 0)
  const today = new Date().setHours(0, 0, 0, 0)
  if (day === today) return `Today, ${time}`
  if (today - day === 86_400_000) return `Yesterday, ${time}`
  return `${d.toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric' })}, ${time}`
}

/**
 * start is the picture to show first. seed is the chat's media already loaded (newest first, as the server
 * sends it) and seedMore whether there's older; without it, the media is loaded until start is found.
 * onJump goes to a message in the chat (and the viewer closes).
 */
export function MediaViewer({ start, seed, seedMore = true, onJump, onClose }: {
  start: ChatMessage
  seed?: ChatMessage[]
  seedMore?: boolean
  onJump?: (id: number) => void
  onClose: () => void
}) {
  const conversationId = start.conversationId
  const seeded = !!seed?.some((m) => m.id === start.id)
  const [items, setItems] = useState<ChatMessage[]>(seeded ? seed! : [start])
  const [more, setMore] = useState(seeded ? seedMore : false)
  const [currentId, setCurrentId] = useState(start.id)
  const [chrome, setChrome] = useState(true)
  const [forwarding, setForwarding] = useState<ChatMessage | null>(null)
  const loading = useRef(false)

  // Opened from the chat: load the chat's media, newest first, until the picture tapped is among it.
  useEffect(() => {
    if (seeded) return
    let alive = true
    ;(async () => {
      let all: ChatMessage[] = []
      let hasMore = true
      for (let guard = 0; guard < 30 && hasMore && !all.some((m) => m.id === start.id); guard++) {
        const page = await social.sharedInChat(conversationId, 'media', all[all.length - 1]?.id).catch(() => null)
        if (!page) return
        all = [...all, ...page]
        hasMore = page.length >= PAGE
      }
      if (!alive) return
      if (!all.some((m) => m.id === start.id)) all = [...all, start].sort((a, b) => b.id - a.id)
      setItems(all)
      setMore(hasMore)
    })()
    return () => { alive = false }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  // Left to right is oldest to newest.
  const list = [...items].reverse()
  const index = Math.max(0, list.findIndex((m) => m.id === currentId))
  const current = list[index] ?? start

  // Near the oldest: load older ones (they go on the left, so the picture shown stays put).
  useEffect(() => {
    const oldest = items[items.length - 1]
    if (index > 2 || !more || !oldest || loading.current) return
    loading.current = true
    social.sharedInChat(conversationId, 'media', oldest.id)
      .then((page) => { setItems((old) => [...old, ...page.filter((m) => !old.some((o) => o.id === m.id))]); setMore(page.length >= PAGE) })
      .catch(() => setMore(false))
      .finally(() => { loading.current = false })
  }, [index, more, items, conversationId])

  const go = useCallback((to: number) => {
    const target = list[Math.min(list.length - 1, Math.max(0, to))]
    if (target) setCurrentId(target.id)
  }, [list])

  useEffect(() => {
    // On the document while it captures, so Esc closes only the top thing (Forward, then the viewer), not
    // the sheet under it as well.
    const key = (e: KeyboardEvent) => {
      if (forwarding) {
        if (e.key === 'Escape') { e.stopPropagation(); setForwarding(null) }
        return
      }
      if (e.key === 'ArrowLeft') go(index - 1)
      else if (e.key === 'ArrowRight') go(index + 1)
      else if (e.key === 'Escape') { e.stopPropagation(); onClose() }
    }
    document.addEventListener('keydown', key, true)
    return () => document.removeEventListener('keydown', key, true)
  }, [go, index, onClose, forwarding])

  const forward = (m: ChatMessage, to: number[]) =>
    social.forward(conversationId, m.id, to)
      .then(() => { refreshConversationsSoon(); toast(to.length > 1 ? `Forwarded to ${to.length} chats` : 'Forwarded') })
      .catch((e) => toast((e as Error).message || "Couldn't forward it"))
  const currentUrl = useFriendsServerPicture(social.imagePath(current))
  const sender = current.sender.id === me()?.id ? 'You' : current.sender.displayName

  return createPortal(
    <div className="media-viewer" role="dialog" aria-label="Photos">
      <Stage list={list} index={index} onGo={go} onClose={onClose} onTap={() => setChrome((c) => !c)} />
      <div className={`mv-bar top${chrome ? '' : ' hidden'}`}>
        <IconButton icon="arrow_back" label="Close" onClick={onClose} />
        <Avatar name={current.sender.displayName} userKey={current.sender.username} user={current.sender} size={36} />
        <div style={{ flex: 1, minWidth: 0 }}>
          <div className="title-small ellipsis">{sender}</div>
          <div className="body-small ellipsis" style={{ opacity: 0.75 }}>{whenSent(current.createdAt)}{list.length > 1 ? ` · ${index + 1} of ${list.length}${more ? '+' : ''}` : ''}</div>
        </div>
        {onJump && <IconButton icon="chat" label="Show in chat" onClick={() => { onClose(); onJump(current.id) }} />}
        <IconButton icon="forward" label="Forward" onClick={() => setForwarding(current)} />
        {currentUrl && (
          <a className="icon-btn" href={currentUrl} download={`jukebox-${current.id}.${current.image?.kind === 'gif' ? 'gif' : 'jpg'}`} aria-label="Save" title="Save">
            <Icon name="download" />
          </a>
        )}
      </div>
      {index > 0 && <button className={`mv-arrow left${chrome ? '' : ' hidden'}`} aria-label="Previous" onClick={() => go(index - 1)}><Icon name="chevron_right" /></button>}
      {index < list.length - 1 && <button className={`mv-arrow right${chrome ? '' : ' hidden'}`} aria-label="Next" onClick={() => go(index + 1)}><Icon name="chevron_right" /></button>}
      <div className={`mv-bar bottom${chrome ? '' : ' hidden'}`}>
        {current.body && <div className="body-medium mv-caption">{current.body}</div>}
        {list.length > 1 && <Strip list={list} index={index} onPick={(i) => go(i)} />}
      </div>
      {forwarding && <ForwardDialog onClose={() => setForwarding(null)} onForward={(to) => { const m = forwarding; setForwarding(null); void forward(m, to) }} />}
    </div>,
    document.body,
  )
}

/** The pictures side by side, moved by swiping; the one shown can be zoomed and moved around. */
function Stage({ list, index, onGo, onClose, onTap }: { list: ChatMessage[]; index: number; onGo: (i: number) => void; onClose: () => void; onTap: () => void }) {
  const box = useRef<HTMLDivElement>(null)
  const [drag, setDrag] = useState({ x: 0, y: 0, active: false })
  const [zoom, setZoom] = useState({ scale: 1, x: 0, y: 0 })
  const gesture = useRef<{
    pointers: Map<number, { x: number; y: number }>
    startX: number; startY: number; startAt: number; axis: 'x' | 'y' | null; moved: boolean
    pinchDist: number; pinchScale: number; panX: number; panY: number; lastTap: number
  }>({ pointers: new Map(), startX: 0, startY: 0, startAt: 0, axis: null, moved: false, pinchDist: 0, pinchScale: 1, panX: 0, panY: 0, lastTap: 0 })
  const tapTimer = useRef<number | undefined>(undefined)

  // A new picture starts unzoomed.
  const shownId = list[index]?.id
  useEffect(() => { setZoom({ scale: 1, x: 0, y: 0 }) }, [shownId])
  useEffect(() => () => clearTimeout(tapTimer.current), [])

  const distance = (m: Map<number, { x: number; y: number }>) => {
    const [a, b] = [...m.values()]
    return Math.hypot(a.x - b.x, a.y - b.y)
  }
  const down = (e: ReactPointerEvent) => {
    const g = gesture.current
    ;(e.currentTarget as HTMLElement).setPointerCapture(e.pointerId)
    g.pointers.set(e.pointerId, { x: e.clientX, y: e.clientY })
    if (g.pointers.size === 2) {
      g.pinchDist = distance(g.pointers)
      g.pinchScale = zoom.scale
      g.moved = true
      return
    }
    Object.assign(g, { startX: e.clientX, startY: e.clientY, startAt: Date.now(), axis: null, moved: false, panX: zoom.x, panY: zoom.y })
  }
  const move = (e: ReactPointerEvent) => {
    const g = gesture.current
    if (!g.pointers.has(e.pointerId)) return
    g.pointers.set(e.pointerId, { x: e.clientX, y: e.clientY })
    if (g.pointers.size === 2) {
      const scale = Math.min(5, Math.max(1, (g.pinchScale * distance(g.pointers)) / g.pinchDist))
      setZoom((z) => (scale === 1 ? { scale: 1, x: 0, y: 0 } : { ...z, scale }))
      return
    }
    const dx = e.clientX - g.startX
    const dy = e.clientY - g.startY
    if (!g.moved && Math.hypot(dx, dy) > 8) g.moved = true
    if (!g.moved) return
    if (zoom.scale > 1) {
      setZoom((z) => ({ ...z, x: g.panX + dx, y: g.panY + dy }))
      return
    }
    g.axis ??= Math.abs(dx) > Math.abs(dy) ? 'x' : 'y'
    setDrag(g.axis === 'x' ? { x: dx, y: 0, active: true } : { x: 0, y: Math.max(0, dy), active: true })
  }
  const up = (e: ReactPointerEvent) => {
    const g = gesture.current
    g.pointers.delete(e.pointerId)
    if (g.pointers.size > 0) return
    const width = box.current?.clientWidth ?? 1
    if (!g.moved) {
      // A tap shows or hides the bars; a second one soon after zooms in or out.
      if (Date.now() - g.lastTap < 300) {
        clearTimeout(tapTimer.current)
        g.lastTap = 0
        const rect = box.current!.getBoundingClientRect()
        setZoom(zoom.scale > 1 ? { scale: 1, x: 0, y: 0 } : {
          scale: ZOOM,
          x: (rect.width / 2 - (e.clientX - rect.left)) * (ZOOM - 1),
          y: (rect.height / 2 - (e.clientY - rect.top)) * (ZOOM - 1),
        })
      } else {
        g.lastTap = Date.now()
        tapTimer.current = window.setTimeout(onTap, 300)
      }
    } else if (g.axis === 'x') {
      const fast = Math.abs(drag.x) / Math.max(1, Date.now() - g.startAt) > 0.5
      if (drag.x < -width * 0.2 || (fast && drag.x < -30)) onGo(index + 1)
      else if (drag.x > width * 0.2 || (fast && drag.x > 30)) onGo(index - 1)
    } else if (g.axis === 'y' && drag.y > 120) {
      onClose()
    }
    setDrag({ x: 0, y: 0, active: false })
  }
  const wheel = (e: React.WheelEvent) => {
    const scale = Math.min(5, Math.max(1, zoom.scale * (e.deltaY < 0 ? 1.15 : 1 / 1.15)))
    setZoom(scale === 1 ? { scale: 1, x: 0, y: 0 } : { ...zoom, scale })
  }

  return (
    <div
      ref={box}
      className="mv-stage"
      onPointerDown={down}
      onPointerMove={move}
      onPointerUp={up}
      onPointerCancel={up}
      onWheel={wheel}
      style={{ background: `rgba(0, 0, 0, ${1 - Math.min(0.6, drag.y / 400)})` }}
    >
      <div
        className="mv-track"
        style={{
          transform: `translate3d(calc(${-index * 100}% + ${drag.x}px), ${drag.y}px, 0) scale(${1 - Math.min(0.25, drag.y / 1200)})`,
          transition: drag.active ? 'none' : 'transform 0.25s ease',
        }}
      >
        {list.map((m, i) => (
          <div key={m.id} className="mv-slide">
            {Math.abs(i - index) <= 1 && <Slide m={m} zoom={i === index ? zoom : undefined} />}
          </div>
        ))}
      </div>
    </div>
  )
}

function Slide({ m, zoom }: { m: ChatMessage; zoom?: { scale: number; x: number; y: number } }) {
  const url = useFriendsServerPicture(social.imagePath(m))
  if (!url) return <div className="skel" style={{ width: 'min(60vw, 320px)', aspectRatio: `${m.image?.width || 4} / ${m.image?.height || 3}`, borderRadius: 8 }} />
  return (
    <img
      src={url}
      alt={m.body || (m.image?.kind === 'gif' ? 'GIF' : 'Photo')}
      draggable={false}
      style={{
        transform: zoom ? `translate(${zoom.x}px, ${zoom.y}px) scale(${zoom.scale})` : undefined,
        transition: 'transform 0.15s ease-out',
        cursor: zoom && zoom.scale > 1 ? 'grab' : 'zoom-in',
      }}
    />
  )
}

/** The thumbnails along the bottom; the one shown is outlined and kept in view. */
function Strip({ list, index, onPick }: { list: ChatMessage[]; index: number; onPick: (i: number) => void }) {
  const row = useRef<HTMLDivElement>(null)
  useEffect(() => {
    row.current?.querySelector<HTMLElement>('[data-current]')?.scrollIntoView({ inline: 'center', block: 'nearest', behavior: 'smooth' })
  }, [index])
  return (
    <div ref={row} className="mv-strip">
      {/* Only the thumbnails near the one shown are loaded (a chat can have hundreds). */}
      {list.map((m, i) => <StripThumb key={m.id} m={m} near={Math.abs(i - index) <= 15} current={i === index} onClick={() => onPick(i)} />)}
    </div>
  )
}

function StripThumb({ m, near, current, onClick }: { m: ChatMessage; near: boolean; current: boolean; onClick: () => void }) {
  const url = useFriendsServerPicture(near ? social.imagePath(m) : undefined)
  return (
    <button className={`mv-thumb${current ? ' current' : ''}`} data-current={current || undefined} onClick={onClick} aria-label="Show this picture">
      {url ? <img src={url} alt="" loading="lazy" draggable={false} /> : <span className="skel" />}
    </button>
  )
}
