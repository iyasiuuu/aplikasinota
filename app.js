'use strict';

const get = (id) => document.getElementById(id);
const editor = get('editor');
const items = get('items');
const notePrefix = 'nota-lunas:nota:';
const draftKey = 'nota-lunas:draf';
const paperKey = 'nota-lunas:ukuran-kertas';
const paperSize = get('paper-size');
const noteDate = get('note-date');
const numbers = new Intl.NumberFormat('id-ID');
const dates = new Intl.DateTimeFormat('id-ID', { dateStyle: 'long', timeZone: 'UTC' });
const rupiah = (value) => 'Rp' + numbers.format(value);
const correctionLevelM = 0;
const blankRow = () => ({ name: '', count: '1', price: '' });
let draftId;
let customDate = false;
let currentNote;
let previewOrigin;

function localDate() {
  const now = new Date();
  return [now.getFullYear(), now.getMonth() + 1, now.getDate()]
    .map((part) => String(part).padStart(2, '0')).join('-');
}

function updateToday() {
  if (!customDate) noteDate.value = localDate();
}

function newId() {
  return Array.from(crypto.getRandomValues(new Uint8Array(16)), (byte) =>
    byte.toString(16).padStart(2, '0')).join('');
}

function parseCount(value) {
  const text = value.trim();
  if (!/^\d{1,4}(?:[.,]\d{1,3})?$/.test(text)) return null;
  const [whole, fraction = ''] = text.split(/[.,]/);
  const count = Number(whole) * 1000 + Number(fraction.padEnd(3, '0'));
  return count > 0 ? count : null;
}

function parsePrice(value) {
  const text = value.trim().replace(/^rp\s*/i, '');
  if (/^\d{1,9}$/.test(text)) return Number(text);
  if (/^\d{1,3}(?:\.\d{3}){1,2}$/.test(text)) return Number(text.replaceAll('.', ''));
  return null;
}

function rowTotal(row) {
  return Number((BigInt(row.count) * BigInt(row.price) + 500n) / 1000n);
}

function noteTotal(rows) {
  return rows.reduce((total, row) => total + rowTotal(row), 0);
}

function readForm() {
  return {
    id: draftId,
    shop: get('shop').value,
    address: get('address').value,
    date: noteDate.value,
    reference: get('reference').value,
    rows: Array.from(items.children, (card) => ({
      name: card.querySelector('.item-name').value,
      count: card.querySelector('.item-count').value,
      price: card.querySelector('.item-price').value
    }))
  };
}

function normalizeRows(rows) {
  return rows.map((row) => ({
    name: row.name.trim(),
    count: parseCount(row.count),
    price: parsePrice(row.price)
  }));
}

function readHistory() {
  const notes = [];
  for (let index = 0; index < localStorage.length; index++) {
    const key = localStorage.key(index);
    if (!key || !key.startsWith(notePrefix)) continue;
    const note = JSON.parse(localStorage.getItem(key));
    if (note?.id && Array.isArray(note.rows)) notes.push(note);
  }
  return notes.sort((first, second) => second.savedAt - first.savedAt);
}

function fallbackDraft() {
  let recent;
  try {
    recent = readHistory()[0];
  } catch {
    message('Penyimpanan perangkat tidak tersedia.');
  }
  return {
    id: newId(),
    shop: recent?.shop ?? '',
    address: recent?.address ?? '',
    reference: '',
    rows: [blankRow()]
  };
}

function rememberDraft() {
  try {
    sessionStorage.setItem(draftKey, JSON.stringify({ ...readForm(), customDate }));
  } catch {
    // Editing still works when the browser blocks session storage.
  }
}

function loadDraft() {
  try {
    const draft = JSON.parse(sessionStorage.getItem(draftKey));
    if (draft?.id && draft.rows?.length) return draft;
  } catch {
    // Start with an empty draft when session storage is unavailable.
  }
  return fallbackDraft();
}

function message(text = '') {
  const notice = get('notice');
  notice.textContent = text;
  notice.hidden = !text;
}

function refreshEditor() {
  updateToday();
  const rows = normalizeRows(readForm().rows).filter((row) => row.count !== null && row.price !== null);
  get('editor-total').textContent = rupiah(noteTotal(rows));
  get('editor-error').hidden = true;
  for (const button of items.querySelectorAll('.remove-button')) {
    button.hidden = items.children.length === 1;
  }
  rememberDraft();
}

function appendRow(row) {
  const card = get('item-template').content.firstElementChild.cloneNode(true);
  const name = card.querySelector('.item-name');
  name.value = row.name;
  card.querySelector('.item-count').value = row.count;
  card.querySelector('.item-price').value = row.price;
  card.querySelector('.remove-button').addEventListener('click', () => {
    card.remove();
    refreshEditor();
    get('add').focus();
  });
  items.append(card);
  return name;
}

function fillDraft(draft) {
  draftId = draft.id;
  customDate = draft.customDate === true;
  if (customDate) noteDate.value = draft.date;
  for (const [id, value] of [
    ['shop', draft.shop], ['address', draft.address], ['reference', draft.reference]
  ]) {
    const input = get(id);
    input.value = value;
    input.setCustomValidity('');
  }
  items.replaceChildren();
  for (const row of draft.rows) appendRow(row);
  refreshEditor();
}

function show(view) {
  for (const name of ['editor', 'history', 'preview']) get(name).hidden = name !== view;
  get('back').hidden = view === 'editor';
  const inHistory = view === 'history' || (view === 'preview' && previewOrigin === 'history');
  get('new-tab').setAttribute('aria-pressed', String(!inHistory));
  get('history-tab').setAttribute('aria-pressed', String(inHistory));
  message();
  window.scrollTo(0, 0);
}

function showEditor() {
  updateToday();
  show('editor');
  get('shop').focus({ preventScroll: true });
}

function line(name, amount, detail = '', tag = 'div') {
  const row = document.createElement(tag);
  row.className = 'line';
  const label = document.createElement('span');
  label.textContent = name;
  if (detail) {
    const description = document.createElement('small');
    description.textContent = detail;
    label.append(description);
  }
  const price = document.createElement('strong');
  price.textContent = rupiah(amount);
  row.append(label, price);
  return row;
}

function noteReference(note) {
  return note.reference ? 'Nota ' + note.reference : '';
}

function formatNoteDate(note) {
  const recordedDate = new Date(note.date + 'T00:00:00Z');
  const date = Number.isNaN(recordedDate.getTime()) ? new Date(note.savedAt) : recordedDate;
  return Number.isNaN(date.getTime()) ? '' : dates.format(date);
}

function noteMeta(note) {
  return [noteReference(note), formatNoteDate(note)].filter(Boolean).join(' • ');
}

function itemDetail(row) {
  return numbers.format(row.count / 1000) + ' × ' + rupiah(row.price);
}

function qrPayload(note) {
  const date = formatNoteDate(note);
  return [
    'NOTA LUNAS',
    note.shop,
    ...(note.address ? [note.address] : []),
    ...(note.reference ? [noteReference(note)] : []),
    ...(date ? ['Tanggal ' + date] : []),
    '',
    ...note.rows.map((row) => row.name + ' | ' + itemDetail(row) + ' = ' + rupiah(rowTotal(row))),
    '',
    'Total ' + rupiah(noteTotal(note.rows))
  ].join('\n');
}

function renderCode(payload) {
  const canvas = get('qr');
  const qr = new ReceiptQr(-1, correctionLevelM);
  qr.addData(payload);
  try {
    qr.make();
  } catch (error) {
    if (!error.message.startsWith('code length overflow.')) throw error;
    get('receipt-code').hidden = true;
    get('qr-error').hidden = false;
    return;
  }

  get('receipt-code').hidden = false;
  get('qr-error').hidden = true;
  const blocks = qr.getModuleCount();
  const size = 8;
  const margin = 4;
  canvas.width = canvas.height = (blocks + 2 * margin) * size;
  const context = canvas.getContext('2d');
  context.fillStyle = '#fff';
  context.fillRect(0, 0, canvas.width, canvas.height);
  context.fillStyle = '#141914';
  for (let row = 0; row < blocks; row++) {
    for (let column = 0; column < blocks; column++) {
      if (qr.isDark(row, column)) {
        context.fillRect((column + margin) * size, (row + margin) * size, size, size);
      }
    }
  }
}

function renderPreview(note, origin) {
  currentNote = note;
  previewOrigin = origin;
  get('print-shop').textContent = note.shop;
  get('print-address').textContent = note.address;
  get('print-address').hidden = !note.address;
  const meta = get('print-meta');
  meta.textContent = noteMeta(note);
  meta.hidden = !meta.textContent;
  get('print-items').replaceChildren(...note.rows.map((row) =>
    line(row.name, rowTotal(row), itemDetail(row), 'li')));
  get('print-total').textContent = rupiah(noteTotal(note.rows));
  renderCode(qrPayload(note));

  get('save').hidden = origin === 'history' || origin === 'example';
  get('save').textContent = origin === 'saved' ? 'Nota Baru' : 'Simpan Nota';
  show('preview');
  get('preview-heading').focus({ preventScroll: true });
}

function showHistory() {
  show('history');
  const list = get('history-list');
  list.replaceChildren();
  try {
    const notes = readHistory();
    get('empty-history').hidden = notes.length > 0;
    for (const note of notes) {
      const button = document.createElement('button');
      button.type = 'button';
      button.className = 'card history-entry';
      const detail = document.createElement('p');
      detail.className = 'history-summary';
      detail.textContent = noteMeta(note);
      detail.hidden = !detail.textContent;
      button.append(line(note.shop, noteTotal(note.rows)), detail);
      button.addEventListener('click', () => renderPreview(note, 'history'));
      const item = document.createElement('li');
      item.append(button);
      list.append(item);
    }
  } catch {
    get('empty-history').hidden = true;
    message('Riwayat tidak bisa dibuka. Periksa penyimpanan browser.');
  }
  get('history-heading').focus({ preventScroll: true });
}

function saveCurrentNote() {
  if (previewOrigin === 'saved') {
    showEditor();
    return;
  }
  if (previewOrigin !== 'draft') return;
  let saved = { ...currentNote, savedAt: Date.now() };
  try {
    const key = notePrefix + saved.id;
    const existing = JSON.parse(localStorage.getItem(key));
    if (existing) {
      const { savedAt, ...previous } = existing;
      if (JSON.stringify(previous) === JSON.stringify(currentNote)) saved = existing;
      else saved.id = newId();
    }
    localStorage.setItem(notePrefix + saved.id, JSON.stringify(saved));
  } catch {
    message('Nota belum tersimpan. Periksa ruang penyimpanan dan izin browser, lalu coba lagi.');
    return;
  }
  fillDraft({
    id: newId(),
    shop: saved.shop,
    address: saved.address,
    reference: '',
    rows: [blankRow()]
  });
  renderPreview(saved, 'saved');
  message('Nota tersimpan di riwayat.');
}

function previewDraft(event) {
  event.preventDefault();
  updateToday();
  const form = readForm();
  const rows = normalizeRows(form.rows);
  get('shop').setCustomValidity(form.shop.trim() ? '' : 'Isi nama toko.');
  Array.from(items.children).forEach((card, index) => {
    const row = rows[index];
    card.querySelector('.item-name').setCustomValidity(row.name ? '' : 'Isi nama barang.');
    card.querySelector('.item-count').setCustomValidity(row.count === null ? 'Isi jumlah yang lebih dari nol.' : '');
    card.querySelector('.item-price').setCustomValidity(row.price === null ? 'Isi harga dalam rupiah, misalnya 75000.' : '');
  });
  if (!editor.reportValidity()) return;
  if (!Number.isSafeInteger(noteTotal(rows))) {
    get('editor-error').textContent = 'Total terlalu besar. Periksa jumlah dan harga barang.';
    get('editor-error').hidden = false;
    return;
  }
  renderPreview({
    ...form,
    shop: form.shop.trim(),
    address: form.address.trim(),
    reference: form.reference.trim(),
    rows
  }, 'draft');
}

editor.addEventListener('input', (event) => {
  if (event.target === noteDate) customDate = true;
  event.target.setCustomValidity('');
  refreshEditor();
});
get('use-today').addEventListener('click', () => {
  customDate = false;
  refreshEditor();
});
document.addEventListener('visibilitychange', () => {
  if (!document.hidden) updateToday();
});
editor.addEventListener('submit', previewDraft);
get('add').addEventListener('click', () => {
  appendRow(blankRow()).focus();
  refreshEditor();
});
get('new-tab').addEventListener('click', showEditor);
get('history-tab').addEventListener('click', showHistory);
function goBack() {
  if (!get('editor').hidden) return false;
  if (!get('preview').hidden && previewOrigin === 'history') showHistory();
  else showEditor();
  return true;
}

get('back').addEventListener('click', goBack);
window.notaBack = goBack;
get('save').addEventListener('click', saveCurrentNote);
function applyPaperSize() {
  document.documentElement.dataset.paper = paperSize.value;
}

try {
  const preferredPaper = localStorage.getItem(paperKey);
  if (Array.from(paperSize.options).some((option) => option.value === preferredPaper)) {
    paperSize.value = preferredPaper;
  }
} catch {
  // The selected size is still usable when storage is unavailable.
}
applyPaperSize();
paperSize.addEventListener('change', () => {
  applyPaperSize();
  try {
    localStorage.setItem(paperKey, paperSize.value);
  } catch {
    // The current selection still applies to this print.
  }
});
function documentData(note) {
  return JSON.stringify({
    shop: note.shop,
    address: note.address,
    reference: noteReference(note),
    date: formatNoteDate(note),
    total: rupiah(noteTotal(note.rows)),
    items: note.rows.map((row) => ({
      name: row.name,
      detail: itemDetail(row),
      amount: rupiah(rowTotal(row))
    })),
    qr: get('receipt-code').hidden ? '' : get('qr').toDataURL('image/png')
  });
}

get('print').addEventListener('click', () => {
  if (window.NotaAndroid) window.NotaAndroid.printReceipt(documentData(currentNote), paperSize.value);
  else window.print();
});
const bluetoothPrint = get('print-bluetooth');
bluetoothPrint.hidden = typeof window.NotaAndroid?.printBluetooth !== 'function';
if (!bluetoothPrint.hidden) {
  bluetoothPrint.addEventListener('click', () => {
    window.NotaAndroid.printBluetooth(documentData(currentNote));
  });
}
get('save-pdf').hidden = !window.NotaAndroid;
get('save-pdf').addEventListener('click', () => {
  window.NotaAndroid.savePdf(documentData(currentNote), paperSize.value);
});
get('apk-download').hidden = Boolean(window.NotaAndroid);

fillDraft(loadDraft());
if (new URLSearchParams(location.search).get('contoh') === '1') {
  renderPreview({
    shop: 'Toko Bapak',
    address: 'Jl. Melati No. 12',
    reference: '018',
    date: localDate(),
    rows: [
      { name: 'Beras 5 kg', count: 1000, price: 75000 },
      { name: 'Gula pasir 1 kg', count: 1000, price: 18000 }
    ]
  }, 'example');
}

if (!window.NotaAndroid && 'serviceWorker' in navigator && /^https?:$/.test(location.protocol)) {
  navigator.serviceWorker.register('./sw.js').catch(() => {
    // The site can still be used online if registration is unavailable.
  });
}
