import { ArrowLeft, ChevronLeft, ChevronRight, X } from 'lucide-react'
import { useEffect, useRef, type ReactNode } from 'react'
import { Link } from 'react-router-dom'

export function Modal({ title, children, close, full = false }: {
  title: string; children: ReactNode; close: () => void; full?: boolean
}) {
  const ref = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    const dialog = ref.current!
    dialog.showModal()
    return () => dialog.close()
  }, [])
  return <dialog ref={ref} className={full ? 'now-playing' : 'sheet'} aria-label={title}
    onClick={event => { if (event.target === ref.current && !full) close() }}
    onCancel={event => { event.preventDefault(); close() }}>
    <div className="sheet-body">
      {!full && <header className="section-heading"><h2>{title}</h2><button className="icon-button" aria-label="Close" onClick={close}><X /></button></header>}
      {children}
    </div>
  </dialog>
}

export function Shelf({ title, to, action, children }: { title: string; to?: string; action?: ReactNode; children: ReactNode }) {
  const ref = useRef<HTMLElement>(null)
  function scroll(dir: number) {
    const rail = ref.current?.querySelector('.rail')
    if (rail) rail.scrollBy({ left: dir * rail.clientWidth * 0.86, behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth' })
  }
  return <section ref={ref}>
    <div className="section-heading"><h2>{title}</h2>
      <div className="actions">{action}{to && <Link to={to}>See all <ChevronRight size={15} /></Link>}
        <button className="icon-button scroll-rail" onClick={() => scroll(-1)} aria-label={`Previous ${title}`}><ChevronLeft /></button>
        <button className="icon-button scroll-rail" onClick={() => scroll(1)} aria-label={`More ${title}`}><ChevronRight /></button>
      </div>
    </div>{children}
  </section>
}

export function Heading({ title, meta, children, back }: { title: string; meta?: ReactNode; children?: ReactNode; back?: [string, string] }) {
  return <div className="page-heading"><div>{back && <Link className="back" to={back[0]}><ArrowLeft size={16} />{back[1]}</Link>}
    <h1>{title}</h1>{meta && <p>{meta}</p>}</div>{children && <div className="actions">{children}</div>}</div>
}

export function Tabs({ items, active, select }: { items: string[]; active: string; select: (item: string) => void }) {
  return <div className="tabs">{items.map(item => <button key={item} aria-pressed={item === active} onClick={() => select(item)}>{item}</button>)}</div>
}
