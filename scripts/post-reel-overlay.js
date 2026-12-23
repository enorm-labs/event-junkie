// post-reel-overlay.js — runs in every page post-reel.mjs records (addInitScript): the tap dot, the subtitle in the sticker's
// meme type, and the staged push banner. None of it is part of the site; it is drawn over the recording only.
;(() => {
  const css = `
    #reel-layer { position: fixed; inset: 0; z-index: 2147483647; pointer-events: none; font-family: 'Geist Variable', G, sans-serif }
    #reel-layer .dot { position: fixed; width: 44px; height: 44px; margin: -22px 0 0 -22px; border-radius: 50%;
      background: rgb(255 255 255 / 0.55); border: 3px solid rgb(17 17 17 / 0.75); animation: reel-dot 0.6s ease-out forwards }
    @keyframes reel-dot { from { transform: scale(0.6); opacity: 1 } to { transform: scale(1.3); opacity: 0 } }
    #reel-layer .sub { position: fixed; left: 18px; right: 18px; top: 58%; text-align: center; font-weight: 800;
      font-size: 27px; line-height: 1.18; color: #ffe100; -webkit-text-stroke: 7px #111; paint-order: stroke fill;
      letter-spacing: -0.01em; opacity: 0; transform: translateY(8px); transition: opacity 0.18s, transform 0.18s }
    #reel-layer .sub.on { opacity: 1; transform: none }
    #reel-layer .sub.white { color: #fff }
    #reel-layer .push { position: fixed; left: 8px; right: 8px; top: 8px; display: flex; gap: 10px; align-items: center;
      padding: 12px 14px; border-radius: 20px; background: rgb(245 245 245 / 0.94); color: #111;
      box-shadow: 0 8px 30px rgb(0 0 0 / 0.25); transform: translateY(-130%); transition: transform 0.35s cubic-bezier(.2,.9,.3,1.2) }
    #reel-layer .push.on { transform: none }
    #reel-layer .push .icon { flex: none; width: 38px; height: 38px; border-radius: 9px; background: #111; color: #fff;
      display: grid; place-items: center; font-weight: 900; font-size: 15px }
    #reel-layer .push .text { min-width: 0; flex: 1; font-size: 13.5px; line-height: 1.3 }
    #reel-layer .push .head { display: flex; justify-content: space-between; font-weight: 650 }
    #reel-layer .push .head span { font-weight: 400; color: #666 }
    #reel-layer .push .body { overflow: hidden; text-overflow: ellipsis; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical }
  `
  // The site sets Trusted Types, so no innerHTML: every element is made by hand.
  const div = (className, text) => Object.assign(document.createElement('div'), { className, textContent: text ?? '' })
  function layer() {
    let el = document.getElementById('reel-layer')
    if (!el) {
      const style = document.createElement('style')
      style.textContent = css
      document.documentElement.append(style)
      el = document.createElement('div')
      el.id = 'reel-layer'
      el.append(div('sub'), div('push'))
      document.documentElement.append(el)
    }
    return el
  }
  window.addEventListener(
    'pointerdown',
    (event) => {
      const dot = document.createElement('div')
      dot.className = 'dot'
      dot.style.left = `${event.clientX}px`
      dot.style.top = `${event.clientY}px`
      layer().append(dot)
      setTimeout(() => dot.remove(), 700)
    },
    true,
  )
  window.__reel = {
    say(text, { white = false, top } = {}) {
      const sub = layer().querySelector('.sub')
      sub.classList.toggle('on', Boolean(text))
      sub.classList.toggle('white', white)
      sub.style.top = top ?? ''
      if (text) sub.textContent = text
    },
    push(title, body) {
      const push = layer().querySelector('.push')
      const head = div('head', title)
      head.append(Object.assign(document.createElement('span'), { textContent: 'now' }))
      const text = div('text')
      text.append(head, div('body', body))
      push.replaceChildren(div('icon', 'EJ'), text)
      requestAnimationFrame(() => push.classList.add('on'))
    },
  }
})()
