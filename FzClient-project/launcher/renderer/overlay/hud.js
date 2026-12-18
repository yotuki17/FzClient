'use strict';
// One widget of the HUD in its own small window (src/core/hudlayer.js). Draws what it is told, says how big that is.
let box = null, seq = 0;

const tell = () => {
  if (!box || box.classList.contains('empty')) { fzh.size(seq, 0, 0); return; }
  const r = box.getBoundingClientRect();
  fzh.size(seq, r.width, r.height);
};

fzh.onSet(m => {
  setLang(m.lang);
  seq = m.seq;
  if (!box) {
    box = HudView.make(m.id, tell);   // (tell again when a notice has left)
    document.body.appendChild(box);
  }
  if (m.fresh && m.id === 'toast') box.firstChild.textContent = '';   // notices of before it was hidden
  HudView.draw(box, m.view, m.place);
  // the window follows a moment later: until then the widget stays at the edge it belongs to
  document.body.className = 'hudwin ' + m.place.ax + ' ' + m.place.ay;
  tell();
});
