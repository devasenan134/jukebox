import { useEffect, useRef, useState, type ReactNode } from 'react'
import type { ChatMessage, Conversation, SharedKind } from '../api/socialTypes'
import { isClip } from '../api/types'
import { social } from '../api/social'
import { Avatar, useFriendsServerPicture } from './avatars'
import { playShared } from './ChatMedia'
import { VoicePlayer } from './Voice'
import { me, useSocial } from './social'
import { dmPartner, shortTime } from '../screens/FriendsScreen'
import { Cover, formatDuration } from '../ui/components'
import { Icon, IconButton, Sheet } from '../ui/kit'

// What's been shared in a chat, like WhatsApp's "Media, links and docs" (ui/social/ChatInfo.kt): a row on the
// chat's info sheet with the newest pictures, opening tabs of photos and GIFs, links, songs and voice messages.
// Each one can be opened (picture, link, song, recording) or found in the chat.

const PAGE = 60
const TABS: [SharedKind, string][] = [['media', 'Media'], ['links', 'Links'], ['songs', 'Songs'], ['voice', 'Voice']]

/** The web addresses in a message's text, in order (an address starting "www." gets https:// in front). */
function linksIn(text: string): string[] {
  return (text.match(/\b(?:https?:\/\/|www\.)[^\s<>"']+/gi) ?? [])
    .map((l) => l.replace(/[.,;:!?)\]}'"]+$/, ''))
    .map((l) => (/^www\./i.test(l) ? `https://${l}` : l))
}

/** A DM's info sheet: who it's with, and what's been shared. Groups show the shared row in their members sheet. */
export function ChatInfoSheet({ conversation, onJump, onClose }: { conversation: Conversation; onJump: (id: number) => void; onClose: () => void }) {
  const partner = dmPartner(conversation)
  const friend = useSocial((s) => s.friends.find((f) => f.user.id === partner?.id))
  const [shared, setShared] = useState(false)
  if (!partner) return null
  return (
    <Sheet onClose={onClose}>
      {shared ? <SharedView conversation={conversation} onJump={onJump} onBack={() => setShared(false)} /> : (
        <>
          <div style={{ display: 'flex', flexDirection: 'column', alignItems: 'center', gap: 4, padding: '0 16px 12px' }}>
            <Avatar name={partner.displayName} userKey={partner.username} user={partner} online={friend?.online} size={96} />
            <div className="headline-small ellipsis" style={{ marginTop: 8, maxWidth: '100%' }}>{partner.displayName}</div>
            <div className="body-medium muted">@{partner.username}{friend?.online ? ' · Online' : ''}</div>
            {friend?.nowPlaying && <div className="body-small primary-text ellipsis" style={{ maxWidth: '100%' }}>♪ Listening to {friend.nowPlaying.title}</div>}
          </div>
          <SharedRow conversationId={conversation.id} onOpen={() => setShared(true)} />
        </>
      )}
    </Sheet>
  )
}

/** "Media, links and songs ›" with the newest few pictures under it. */
export function SharedRow({ conversationId, onOpen }: { conversationId: number; onOpen: () => void }) {
  const [recent, setRecent] = useState<ChatMessage[]>([])
  useEffect(() => {
    social.sharedInChat(conversationId, 'media').then((r) => setRecent(r.slice(0, 4))).catch(() => {})
  }, [conversationId])
  return (
    <div className="list-row" onClick={onOpen} style={{ display: 'block', padding: '10px 16px' }} data-testid="chat-shared">
      <div style={{ display: 'flex', alignItems: 'center' }}>
        <span className="title-small" style={{ flex: 1 }}>Media, links and songs</span>
        <Icon name="chevron_right" />
      </div>
      {recent.length > 0 && (
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(4, 1fr)', gap: 6, marginTop: 8 }}>
          {recent.map((m) => <Thumb key={m.id} m={m} />)}
        </div>
      )}
    </div>
  )
}

/** The tabs of what's been shared, newest first, loading more as you scroll down. */
export function SharedView({ conversation, onJump, onBack }: { conversation: Conversation; onJump: (id: number) => void; onBack: () => void }) {
  const [tab, setTab] = useState<SharedKind>('media')
  const [items, setItems] = useState<ChatMessage[] | null>(null)
  const [more, setMore] = useState(false)
  const [failed, setFailed] = useState(false)
  const [viewing, setViewing] = useState<ChatMessage | null>(null)
  const loading = useRef(false)

  useEffect(() => {
    let alive = true
    setItems(null)
    setFailed(false)
    social.sharedInChat(conversation.id, tab)
      .then((r) => { if (alive) { setItems(r); setMore(r.length >= PAGE) } })
      .catch(() => alive && setFailed(true))
    return () => { alive = false }
  }, [conversation.id, tab])

  const loadMore = () => {
    const last = items?.[items.length - 1]
    if (!more || !last || loading.current) return
    loading.current = true
    social.sharedInChat(conversation.id, tab, last.id)
      .then((r) => { setItems((old) => [...(old ?? []), ...r]); setMore(r.length >= PAGE) })
      .catch(() => setMore(false))
      .finally(() => { loading.current = false })
  }
  const jump = (id: number) => { setViewing(null); onJump(id) }
  const myId = me()?.id
  const who = (m: ChatMessage) => `${m.sender.id === myId ? 'You' : m.sender.displayName} · ${shortTime(m.createdAt)}`
  const empty = { media: 'No photos or GIFs yet', links: 'No links yet', songs: 'No songs shared yet', voice: 'No voice messages yet' }[tab]

  return (
    <div style={{ display: 'flex', flexDirection: 'column', minHeight: '50dvh' }}>
      <div style={{ display: 'flex', alignItems: 'center', gap: 4, padding: '0 8px' }}>
        <IconButton icon="arrow_back" label="Back" onClick={onBack} />
        <div className="title-medium ellipsis" style={{ flex: 1 }}>Media, links and songs</div>
      </div>
      <div className="chips" role="tablist" style={{ display: 'flex', gap: 8, padding: '8px 16px', flexWrap: 'wrap' }}>
        {TABS.map(([key, label]) => (
          <button key={key} role="tab" aria-selected={tab === key} className={`chip${tab === key ? ' selected' : ''}`} onClick={() => setTab(key)}>{label}</button>
        ))}
      </div>
      {failed ? <Hint>Couldn't load this right now</Hint>
        : items == null ? <Hint>Loading…</Hint>
          : items.length === 0 ? <Hint>{empty}</Hint>
            : tab === 'media' ? (
              <div style={{ display: 'grid', gridTemplateColumns: 'repeat(3, 1fr)', gap: 4, padding: '4px 16px 16px' }}>
                {items.map((m) => <Thumb key={m.id} m={m} onClick={() => setViewing(m)} />)}
              </div>
            ) : (
              <div style={{ paddingBottom: 12 }}>
                {items.flatMap((m) => {
                  const find = <IconButton icon="chat" label="Show in chat" onClick={(e) => { e.stopPropagation(); jump(m.id) }} />
                  if (tab === 'links') {
                    return linksIn(m.body).map((url, i) => (
                      <div key={`${m.id}-${i}`} className="list-row" style={{ cursor: 'default', paddingRight: 8 }}>
                        <a href={url} target="_blank" rel="noopener noreferrer" style={{ display: 'flex', alignItems: 'center', gap: 12, flex: 1, minWidth: 0, color: 'inherit', textDecoration: 'none' }}>
                          <span style={{ width: 44, height: 44, borderRadius: 8, background: 'var(--surface-container-high)', display: 'flex', alignItems: 'center', justifyContent: 'center', flexShrink: 0 }}>
                            <Icon name="link" />
                          </span>
                          <div style={{ flex: 1, minWidth: 0 }}>
                            <div className="title-small ellipsis">{hostOf(url)}</div>
                            <div className="body-small primary-text ellipsis">{url}</div>
                            <div className="body-small muted ellipsis">{who(m)}</div>
                          </div>
                        </a>
                        {find}
                      </div>
                    ))
                  }
                  if (tab === 'songs' && m.song) {
                    const song = m.song
                    return [(
                      <div key={m.id} className="list-row" onClick={() => playShared(song)} title="Play">
                        <Cover coverArt={song.coverArt} size={150} corner={6} style={{ width: 44, height: 44, flexShrink: 0 }} />
                        <div className="text" style={{ flex: 1, minWidth: 0 }}>
                          <div className="title-small ellipsis">{song.title}</div>
                          <div className="body-small muted ellipsis">
                            {song.artist}{isClip(song) && ` · clip ${formatDuration(song.clipStartMs! / 1000)}–${formatDuration(song.clipEndMs! / 1000)}`}
                          </div>
                          <div className="body-small muted ellipsis">{who(m)}</div>
                        </div>
                        {find}
                      </div>
                    )]
                  }
                  return [(
                    <div key={m.id} className="list-row" style={{ cursor: 'default' }}>
                      <div style={{ flex: 1, minWidth: 0 }}>
                        <VoicePlayer m={m} />
                        <div className="body-small muted ellipsis" style={{ marginTop: 2 }}>{who(m)}</div>
                      </div>
                      {find}
                    </div>
                  )]
                })}
              </div>
            )}
      {more && items && <Sentinel onSeen={loadMore} />}
      {viewing && <PictureViewer m={viewing} caption={who(viewing)} onJump={() => jump(viewing.id)} onClose={() => setViewing(null)} />}
    </div>
  )
}

/** A square crop of a message's picture. */
function Thumb({ m, onClick }: { m: ChatMessage; onClick?: () => void }) {
  const url = useFriendsServerPicture(social.imagePath(m))
  const style = { width: '100%', aspectRatio: '1', borderRadius: 6, display: 'block' }
  return url
    ? <img src={url} alt={m.body || (m.image?.kind === 'gif' ? 'GIF' : 'Photo')} loading="lazy" onClick={onClick} style={{ ...style, objectFit: 'cover', cursor: onClick ? 'zoom-in' : undefined }} />
    : <div className="skel" style={style} />
}

/** A picture full size, with Save and Show in chat. */
function PictureViewer({ m, caption, onJump, onClose }: { m: ChatMessage; caption: string; onJump: () => void; onClose: () => void }) {
  const url = useFriendsServerPicture(social.imagePath(m))
  return (
    <div className="scrim center" onClick={(e) => { e.stopPropagation(); onClose() }} style={{ flexDirection: 'column', gap: 12, zIndex: 60 }}>
      {url ? <img src={url} alt="" style={{ maxWidth: '92vw', maxHeight: '72vh', borderRadius: 8 }} /> : <div className="skel" style={{ width: 240, height: 240, borderRadius: 8 }} />}
      <div className="body-medium" style={{ color: '#fff', textAlign: 'center' }}>{m.body ? `${m.body} · ` : ''}{caption}</div>
      <div style={{ display: 'flex', gap: 8 }} onClick={(e) => e.stopPropagation()}>
        <button className="btn tonal" onClick={onJump}><Icon name="chat" size={18} />Show in chat</button>
        {url && (
          <a className="btn tonal" href={url} download={`jukebox-${m.id}.${m.image?.kind === 'gif' ? 'gif' : 'jpg'}`}>
            <Icon name="download" size={18} />Save
          </a>
        )}
      </div>
    </div>
  )
}

/** Calls onSeen when it scrolls into view (the end of a list that has more). */
function Sentinel({ onSeen }: { onSeen: () => void }) {
  const ref = useRef<HTMLDivElement>(null)
  const latest = useRef(onSeen)
  useEffect(() => { latest.current = onSeen })
  useEffect(() => {
    const el = ref.current
    if (!el) return
    const watch = new IntersectionObserver((e) => e[0]?.isIntersecting && latest.current())
    watch.observe(el)
    return () => watch.disconnect()
  }, [])
  return <div ref={ref} style={{ height: 1 }} />
}

const hostOf = (url: string) => {
  try {
    return new URL(url).hostname.replace(/^www\./, '')
  } catch {
    return url
  }
}

const Hint = ({ children }: { children: ReactNode }) => <div className="body-medium muted" style={{ padding: '24px 16px', textAlign: 'center' }}>{children}</div>
