'use strict';
// All text goes in with textContent. Broker documents never become HTML.
const $ = id => document.getElementById(id);
const el = (tag, props = {}, ...kids) => {
  const n = Object.assign(document.createElement(tag), props);
  n.append(...kids.filter(k => k !== null && k !== undefined));
  return n;
};
const STATUS = {
  READING: 'The agent is reading', AWAITING_EMAIL_APPROVAL: 'Email needs your approval', WAITING_FOR_BROKER: 'Waiting for the broker',
  AWAITING_FILE_APPROVAL: 'File needs an underwriter', REFERRED: 'Released to underwriting', CLOSED: 'Closed', FAILED: 'Stopped by an error',
};
let me, current, detail, seen = '', editing = false;

async function api(path, options = {}) {
  const token = document.cookie.split('; ').find(c => c.startsWith('XSRF-TOKEN='));
  const r = await fetch('/api' + path, { ...options, headers: { ...(options.headers || {}), ...(token ? { 'X-XSRF-TOKEN': decodeURIComponent(token.split('=')[1]) } : {}) } });
  if (r.ok) return r.status === 204 ? null : r.json();
  if (r.status === 401 && (r.headers.get('WWW-Authenticate') || '').includes('insufficient_user_authentication')) {
    say('This action needs a fresh login. Taking you there now.');
    setTimeout(() => location.assign('/oauth2/authorization/keycloak?again=1'), 1200);
    throw null;
  }
  if (r.status === 401) { show(false); throw null; }
  const p = await r.json().catch(() => ({}));
  throw new Error(p.detail || 'The server answered ' + r.status + '. Try again.');
}
const send = (path, method, body) => api(path, { method, headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });
const say = text => { $('message').textContent = text || ''; $('message').hidden = !text; };
const attempt = f => async e => {
  const b = e?.currentTarget;
  if (b) b.disabled = true;
  try { say(''); await f(e); } catch (x) { if (x) say(x.message); } finally { if (b) b.disabled = false; }
};
const show = on => { $('login').hidden = on; $('desk').hidden = !on; $('logout').hidden = !on; $('upload').hidden = !(on && me?.canUpload); };

async function queue() {
  const list = await api('/submissions');
  $('queue').replaceChildren(...list.map(s => el('button', { className: s.status.startsWith('AWAITING') ? 'needs' : '', ariaCurrent: String(s.reference === current), onclick: attempt(() => open(s.reference)) },
    el('strong', { textContent: s.insuredName || s.subject }), el('span', { textContent: s.reference + ', ' + STATUS[s.status].toLowerCase() }))));
  if (!list.length) $('queue').append(el('p', { className: 'lead', textContent: 'No submissions yet. Add an email file to start.' }));
  if (!current && list.length) await open((list.find(s => s.status.startsWith('AWAITING')) || list[0]).reference);
}

async function open(reference) {
  const changed = reference !== current;
  current = reference;
  detail = await api('/submissions/' + reference);
  const version = JSON.stringify([detail.submission, detail.pending?.id, detail.analysis?.version, detail.sent, me]);
  if (!changed && (version === seen || editing)) return;
  seen = version;
  editing = false;
  work();
  if (changed || !$('reader').children.length) read(detail.documents[0]);
  for (const b of $('queue').children) b.ariaCurrent = String(b.textContent.includes(reference + ','));
}

function work() {
  const s = detail.submission, a = detail.analysis;
  const open = a ? a.gaps.filter(g => g.blocking).length : 0;
  $('work').replaceChildren(...[
    el('h2', { textContent: s.insuredName || s.subject }),
    el('p', { className: 'lead', textContent: `${STATUS[s.status]}. ${s.reference} from ${s.brokerName || s.brokerEmail}.` + (a ? ` ${a.completeness}% of the fields are known, ${open} open ${open === 1 ? 'item' : 'items'}.` : '') }),
    s.possibleDuplicateOf && el('p', { className: 'warn', textContent: `${s.possibleDuplicateOf} has the same insured and effective date. This can be a duplicate.` }),
    ...(a ? a.flags : []).map(f => el('p', { className: 'warn', textContent: 'Check this document. ' + f })),
    ...detail.sent.filter(m => m.problem).map(m => el('p', { className: 'warn', textContent: m.problem })),
    detail.pending && draft(detail.pending), a && appetite(a), a && a.gaps.length && gaps(a), a && facts(a), a && a.losses && losses(a.losses), history()].filter(k => k instanceof Node));
  $('work').scrollTop = 0;
}

function draft(d) {
  const email = d.kind === 'BROKER_EMAIL', may = email ? me.canApproveEmail : me.canReleaseFile;
  const box = el('section', { className: 'sheet' }, el('h3', { textContent: email ? 'Email to ' + d.recipient : 'File for the underwriter' }));
  const reason = el('input', { type: 'text', placeholder: email ? 'Why not send it?' : 'Why close it?', ariaLabel: 'Reason', maxLength: 1000 });
  const decide = action => attempt(async () => {
    await send(`/submissions/${current}/decision`, 'POST', { draftId: d.id, sha256: d.sha256, action, reason: reason.value });
    say(action === 'APPROVE' ? (email ? 'Email sent.' : 'File released.') : (email ? 'Email not sent. The file goes on with its open items.' : 'Submission closed.'));
    seen = ''; await open(current); await queue();
  });
  const view = email ? el('div', {}, el('p', { textContent: d.subject }), el('p', { className: 'text', textContent: '\n' + d.body })) : el('div', { className: 'md' }, ...markdown(d.body));
  box.append(view);
  if (may) {
    const bar = el('div', { className: 'actions' }, el('button', { textContent: email ? 'Send email' : 'Release file', onclick: decide('APPROVE') }),
      email && el('button', { className: 'quiet', textContent: 'Edit email', onclick: () => edit(box, d) }), reason,
      el('button', { className: 'refuse', textContent: email ? 'Do not send' : 'Close submission', onclick: decide('REJECT') }));
    box.append(bar);
  } else box.append(el('p', { className: 'lead', textContent: 'Only an underwriter can decide on this.' }));
  box.append(el('p', { className: 'hash', textContent: `Version ${d.version} by ${d.author}. Your approval is for exactly this text (${d.sha256.slice(0, 12)}).` }));
  return box;
}

function edit(box, d) {
  editing = true;
  const subject = el('input', { type: 'text', value: d.subject, ariaLabel: 'Subject', maxLength: 200 });
  const body = el('textarea', { className: 'body', value: d.body, ariaLabel: 'Email text', maxLength: 10000 });
  const stop = () => { editing = false; seen = ''; work(); };
  box.replaceChildren(el('h3', { textContent: 'Edit the email to ' + d.recipient }), subject, el('p', { textContent: '\u00a0' }), body, el('div', { className: 'actions' },
    el('button', { textContent: 'Save email', onclick: attempt(async () => {
      await send(`/submissions/${current}/draft`, 'PUT', { draftId: d.id, sha256: d.sha256, subject: subject.value, body: body.value });
      editing = false; seen = ''; await open(current); say('Email saved. Read it once more, then send it.');
    }) }), el('button', { className: 'quiet', textContent: 'Cancel', onclick: stop })));
  body.focus();
}

const section = (title, ...kids) => el('section', {}, el('h3', { textContent: title }), ...kids);
const APPETITE = { IN: 'In appetite', REFER: 'In appetite with a senior underwriter', OUT: 'Outside the appetite', UNDETERMINED: 'Appetite is not known yet' };
const appetite = a => section(APPETITE[a.appetite.decision], a.appetite.rules.length ? el('ul', {}, ...a.appetite.rules.map(r => el('li', { textContent: `${r.id}: ${r.text}` }))) : el('p', { textContent: a.appetite.decision === 'UNDETERMINED' ? 'The state or the industry code is missing.' : 'No rule matched.' }));
const gaps = a => section('What is missing', el('ul', {}, ...a.gaps.map(g => el('li', { textContent: g.question }))));
const facts = a => section('What the documents say', el('table', {}, el('tbody', {},
  ...a.facts.map(f => el('tr', {}, el('th', { scope: 'row', textContent: f.label }), el('td', {}, proof(f)))),
  ...a.conflicts.map(c => el('tr', {}, el('th', { scope: 'row', textContent: c.label + ' (two answers)' }), el('td', {}, ...c.values.flatMap(v => [proof(v), el('br')])))))));
const AMOUNTS = ['annual_revenue', 'subcontractor_cost', 'annual_payroll', 'building_value'];
const shown = f => AMOUNTS.includes(f.field) ? n(f.value) : f.value.replaceAll(/,(?=\S)/g, ', ');
const proof = f => el('button', { textContent: shown(f), title: 'Show the proof', onclick: () => { const e = f.evidence[0]; read(detail.documents.find(d => d.id === e.docId), e); } });
const n = x => Number(x).toLocaleString('en-US');
const losses = l => section('Loss history', el('p', { textContent: `${l.claims} claims, ${l.open} open. Total incurred ${n(l.incurred)}, largest ${n(l.largest)}. Policy years ${l.years.join(', ') || 'unknown'}, valued ${l.valued || 'unknown'}.` }));

function history() {
  const u = detail.usage;
  return el('details', {}, el('summary', { textContent: 'History' }), el('p', { className: 'lead', textContent: u.modelCalls ? `${u.modelCalls} model calls, ${n(u.inputTokens + u.outputTokens)} tokens` + (u.costUsd ? `, $${u.costUsd.toFixed(4)}` : '') : 'No model was used.' }),
    el('table', { className: 'log' }, el('tbody', {}, ...detail.audit.map(e => el('tr', {}, el('td', { textContent: new Date(e.at).toLocaleString() }), el('td', { textContent: e.actor }), el('td', { textContent: e.action.toLowerCase().replaceAll('_', ' ') }))))));
}

function read(doc, evidence) {
  if (!doc) return $('reader').replaceChildren();
  const text = el('div', { className: 'text' });
  doc.pages.forEach((page, i) => {
    if (i) text.append('\n\n');
    const at = evidence && evidence.page === i + 1 ? find(page, evidence.quote) : null;
    if (at) text.append(page.slice(0, at[0]), el('mark', { textContent: page.slice(at[0], at[1]) }), page.slice(at[1]));
    else text.append(page);
  });
  if (!doc.pages.length) text.textContent = 'This file has no readable text. ' + doc.flags.join('. ');
  const original = doc.kind === 'EMAIL' ? null : el('a', { className: 'original', href: `/api/submissions/${current}/documents/${doc.id}/original`, textContent: 'Download the original' });
  $('reader').replaceChildren(el('div', { className: 'tabs', role: 'tablist' }, ...detail.documents.map(d => el('button', { role: 'tab', ariaSelected: String(d.id === doc.id), textContent: d.name + (d.round > 1 ? ` (reply ${d.round - 1})` : ''), onclick: () => read(d) }))), ...[original, text].filter(Boolean));
  const m = $('reader').querySelector('mark');
  if (m) m.scrollIntoView({ block: 'center', behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth' });
}

// White space, colons and table bars can differ between the page and the quote.
function find(page, quote) {
  const words = quote.split(/[\s:|*•]+/).filter(Boolean).map(w => w.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
  const m = words.length && new RegExp(words.join('[\\s:|*•]+'), 'i').exec(page);
  return m ? [m.index, m.index + m[0].length] : null;
}

// Reads only the Markdown that the service writes: headings, lists, tables, quotes and bold.
function markdown(source) {
  const out = [], plain = s => s.replace(/\\(.)/g, '$1');
  const inline = s => s.split(/\*\*(.+?)\*\*/).map((p, i) => i % 2 ? el('strong', { textContent: plain(p) }) : plain(p));
  const cells = l => l.replace(/^\|\s?|\s?\|$/g, '').split(/(?<!\\)\|/).map(c => c.trim());
  const lines = source.split('\n');
  for (let i = 0; i < lines.length; i++) {
    const l = lines[i], h = /^(#{1,2}) (.*)/.exec(l);
    if (h) out.push(el(h[1].length === 1 ? 'h2' : 'h3', {}, ...inline(h[2])));
    else if (l.startsWith('|')) {
      const rows = [];
      for (; lines[i]?.startsWith('|'); i++) if (!/^\|[-|]+$/.test(lines[i])) rows.push(cells(lines[i]));
      i--;
      out.push(el('table', {}, ...rows.map((r, k) => el('tr', {}, ...r.map(c => el(k ? 'td' : 'th', {}, ...inline(c)))))));
    } else if (l.startsWith('- ')) {
      const items = [];
      for (; lines[i]?.startsWith('- '); i++) items.push(el('li', {}, ...inline(lines[i].slice(2))));
      i--;
      out.push(el('ul', {}, ...items));
    } else if (l.startsWith('> ')) out.push(el('blockquote', {}, ...inline(l.slice(2))));
    else if (l.trim()) out.push(el('p', {}, ...inline(l)));
  }
  return out;
}

$('file').onchange = attempt(async () => {
  const f = $('file').files[0];
  $('file').value = '';
  if (!f) return;
  const r = await api('/inbound', { method: 'POST', headers: { 'content-type': 'message/rfc822' }, body: f });
  say(r.created ? (r.round > 1 ? `The reply was added to ${r.reference}.` : `${r.reference} is being read.`) : `This email is already in ${r.reference}.`);
  await open(r.reference); await queue();
});
$('logout').onclick = attempt(async () => { location.assign((await api('/logout', { method: 'POST' })).location); });

(async () => {
  try {
    me = await api('/me');
    $('who').textContent = me.name;
    show(true);
    await queue();
    setInterval(() => { if (!document.hidden) queue().then(() => current && open(current)).catch(x => x && say(x.message)); }, 4000);
  } catch (x) { if (x) say(x.message); }
})();
