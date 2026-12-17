const $ = id => document.getElementById(id);
const driver = localStorage.parkingDriver ||= crypto.randomUUID();
const headers = {"X-Driver-Id": driver, "Content-Type":"application/json"};
let lots = [], sensors = [], bookings = [], selected = 1, online = false, busy = false, token = 0;

async function api(path, method = 'GET', data) {
  const response = await fetch('/api/' + path, {
    method, headers, body: JSON.stringify(data), cache: 'no-store', signal: AbortSignal.timeout(8000)
  });
  if (response.status === 204) return;
  const body = await response.json();
  if (!response.ok) throw new Error(body.message || 'Request failed. Please try again.');
  return body;
}

function node(tag, value, className = '') {
  const element = document.createElement(tag);
  element.textContent = value;
  element.className = className;
  return element;
}

function render() {
  const q = $('query').value.trim().toLowerCase();
  const results = lots.filter(l => (l.name + ' ' + l.district).toLowerCase().includes(q));
  const current = results.find(l => l.id === selected) || results[0];
  if (current) selected = current.id;
  $('detail').hidden = !current;
  $('available').textContent = lots.reduce((sum, l) => sum + l.available, 0);
  $('capacity').textContent = 'of ' + lots.reduce((sum, l) => sum + l.capacity, 0) + ' spaces available';
  const list = $('list');
  const focusId = document.activeElement.dataset.lot;
  list.replaceChildren();
  if (!current) {
    list.append(node('p', online ? 'No matching garages. Try another district.' : 'Waiting for garage data…'));
    return;
  }
  for (const lot of results) {
    const row = node('button', '', 'row');
    row.dataset.lot = lot.id;
    row.setAttribute('aria-pressed', lot.id === selected);
    const desc = node('div', '');
    const mine = bookings.some(b => b.lotId === lot.id);
    desc.append(node('strong', lot.name), node('span', lot.district + (mine ? ' · Reserved by you' : '')));
    row.append(node('b', String(lot.id).padStart(2, '0')), desc,
      node('em', lot.available ? lot.available + ' open' : 'Full', lot.available <= 2 ? 'few' : ''));
    row.onclick = () => {
      selected = lot.id;
      render();
      if (matchMedia('(max-width:740px)').matches) $('detail').scrollIntoView({block:'nearest'});
    };
    list.append(row);
    if (focusId === row.dataset.lot) row.focus({preventScroll:true});
  }
  $('district').textContent = current.district + '  /  Garage ' + String(current.id).padStart(2, '0');
  $('name').textContent = current.name;
  $('open').textContent = current.available;
  $('taken').textContent = current.occupied;
  $('held').textContent = current.reserved;
  $('bays').replaceChildren(...sensors.filter(s => s.lotId === selected).map(s => {
    const bay = node('span', String(s.id).padStart(2, '0'), s.occupied ? 'occupied' : '');
    bay.setAttribute('aria-label', 'Sensor ' + s.id + (s.occupied ? ' occupied' : ' empty'));
    return bay;
  }));
  const mine = bookings.find(b => b.lotId === selected);
  $('book').textContent = busy ? 'Updating…' : mine ? 'Cancel reservation' :
    current.available ? 'Reserve a space' : 'Garage full';
  $('book').disabled = !online || busy || (!mine && !current.available);
  $('book').classList.toggle('cancel', !!mine);
}

async function refresh() {
  const request = ++token;
  try {
    const result = await Promise.all(['lots','sensors','reservations'].map(path => api(path)));
    if (request !== token) return;
    [lots,sensors,bookings] = result;
    online = true;
  } catch {
    if (request !== token) return;
    online = false;
  }
  $('status').textContent = online ? 'Live updates' : 'Offline · retrying';
  $('status').classList.toggle('live', online);
  render();
}

let timer;
$('book').onclick = async () => {
  if (busy) return;
  const lotId = selected;
  const name = lots.find(l => l.id === lotId).name;
  const mine = bookings.find(b => b.lotId === lotId);
  busy = true;
  token++;
  render();
  try {
    if (mine) await api('reservations/' + mine.id, 'DELETE');
    else await api('reservations', 'POST', {driverId: driver, lotId});
    $('message').textContent = (mine ? 'Reservation canceled at ' : 'Space reserved at ') + name;
  } catch (e) {
    $('message').textContent = e.message;
  } finally {
    clearTimeout(timer);
    timer = setTimeout(() => $('message').textContent = '', 4500);
    await refresh();
    busy = false;
    render();
  }
};
$('query').oninput = render;
refresh();
setInterval(() => { if (!busy && !document.hidden) refresh(); }, 4000);
