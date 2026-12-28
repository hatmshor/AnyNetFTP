package com.anynetftp.app.server

object WebUiHtml {
    const val PAGE: String = """<!DOCTYPE html>
<html lang="ar" dir="rtl">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>AnyNetFTP - نقل الملفات</title>
<style>
  :root {
    --bg: #0f172a;
    --card: #1e293b;
    --card-hover: #273549;
    --border: #334155;
    --text: #f1f5f9;
    --muted: #94a3b8;
    --accent: #38bdf8;
    --accent-dark: #0284c7;
    --success: #22c55e;
    --danger: #ef4444;
  }
  * { box-sizing: border-box; margin: 0; padding: 0; }
  body {
    font-family: system-ui, -apple-system, "Segoe UI", Tahoma, Arial, sans-serif;
    background: var(--bg);
    color: var(--text);
    min-height: 100vh;
    padding: 16px;
  }
  .container { max-width: 960px; margin: 0 auto; }
  header {
    display: flex; flex-wrap: wrap; gap: 12px; align-items: center; justify-content: space-between;
    background: var(--card); border: 1px solid var(--border); border-radius: 16px;
    padding: 16px 20px; margin-bottom: 16px;
  }
  .brand { display: flex; align-items: center; gap: 12px; }
  .logo {
    width: 42px; height: 42px; border-radius: 12px;
    background: linear-gradient(135deg, #0ea5e9, #6366f1);
    display: flex; align-items: center; justify-content: center; font-weight: 700; font-size: 18px;
  }
  .brand h1 { font-size: 18px; font-weight: 700; }
  .brand p { font-size: 12px; color: var(--muted); }
  .actions { display: flex; flex-wrap: wrap; gap: 8px; }
  button, .btn {
    border: 1px solid var(--border); background: #263449; color: var(--text);
    padding: 9px 14px; border-radius: 10px; font-size: 13px; font-weight: 600;
    cursor: pointer; text-decoration: none; display: inline-flex; align-items: center; gap: 6px;
    transition: background .15s, border-color .15s;
  }
  button:hover, .btn:hover { background: #33455f; border-color: var(--accent); }
  .btn-primary { background: var(--accent-dark); border-color: var(--accent); }
  .btn-primary:hover { background: #0369a1; }
  .btn-danger { background: #3f1d24; border-color: #7f1d1d; color: #fca5a5; }
  .btn-danger:hover { background: #5a222d; border-color: var(--danger); }
  .badge {
    display: inline-flex; align-items: center; gap: 6px;
    font-size: 12px; padding: 4px 10px; border-radius: 999px;
    background: rgba(34,197,94,.12); color: #86efac; border: 1px solid rgba(34,197,94,.3);
  }
  .badge.readonly {
    background: rgba(251,191,36,.12); color: #fde047; border-color: rgba(251,191,36,.35);
  }
  .breadcrumb {
    display: flex; flex-wrap: wrap; align-items: center; gap: 6px;
    background: var(--card); border: 1px solid var(--border); border-radius: 12px;
    padding: 10px 14px; margin-bottom: 14px; font-size: 13px;
  }
  .breadcrumb button { padding: 4px 8px; border-radius: 7px; font-size: 12px; }
  .dropzone {
    border: 2px dashed var(--border); border-radius: 14px; padding: 20px; text-align: center;
    background: rgba(30,41,59,.55); margin-bottom: 14px; color: var(--muted); font-size: 14px;
    transition: border-color .15s, background .15s;
  }
  .dropzone.drag { border-color: var(--accent); background: rgba(56,189,248,.1); color: var(--text); }
  .progress-wrap { display: none; margin-top: 10px; }
  .progress-bar { width: 100%; height: 8px; background: #0f172a; border-radius: 999px; overflow: hidden; }
  .progress-fill { height: 100%; width: 0%; background: var(--accent); transition: width .12s; }
  .progress-text { font-size: 12px; margin-top: 6px; color: var(--accent); }
  .list-card {
    background: var(--card); border: 1px solid var(--border); border-radius: 16px; overflow: hidden;
  }
  .row {
    display: grid; grid-template-columns: 1fr auto auto; gap: 12px; align-items: center;
    padding: 12px 16px; border-bottom: 1px solid rgba(51,65,85,.6);
  }
  .row:last-child { border-bottom: none; }
  .row:hover { background: var(--card-hover); }
  .name-cell { display: flex; align-items: center; gap: 10px; min-width: 0; cursor: pointer; }
  .icon { font-size: 20px; flex-shrink: 0; }
  .name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 14px; }
  .meta { font-size: 12px; color: var(--muted); white-space: nowrap; }
  .row-actions { display: flex; gap: 6px; }
  .row-actions button, .row-actions a { padding: 6px 10px; font-size: 12px; }
  .empty { padding: 36px; text-align: center; color: var(--muted); font-size: 14px; }
  .modal {
    position: fixed; inset: 0; background: rgba(0,0,0,.78); display: none;
    align-items: center; justify-content: center; padding: 16px; z-index: 99;
  }
  .modal.open { display: flex; }
  .modal-box {
    background: var(--card); border: 1px solid var(--border); border-radius: 16px;
    max-width: 90vw; max-height: 90vh; width: 720px; padding: 16px; display: flex; flex-direction: column; gap: 12px;
  }
  .modal-head { display: flex; justify-content: space-between; align-items: center; gap: 10px; }
  .modal-body { overflow: auto; text-align: center; max-height: 70vh; }
  .modal-body img, .modal-body video { max-width: 100%; max-height: 65vh; border-radius: 10px; }
  .modal-body pre { text-align: left; direction: ltr; background: #0f172a; padding: 12px; border-radius: 10px; overflow: auto; font-size: 12px; }
  .toast {
    position: fixed; bottom: 20px; left: 50%; transform: translateX(-50%);
    background: #0f172a; border: 1px solid var(--accent); color: var(--text);
    padding: 10px 18px; border-radius: 10px; font-size: 13px; display: none; z-index: 120;
  }
  @media (max-width: 640px) {
    .row { grid-template-columns: 1fr; gap: 8px; }
    .meta { font-size: 11px; }
  }
</style>
</head>
<body>
<div class="container">
  <header>
    <div class="brand">
      <div class="logo">FTP</div>
      <div>
        <h1>AnyNetFTP</h1>
        <p>يعمل على الواي فاي / الهوت سبوت / USB Tethering</p>
      </div>
    </div>
    <div class="actions">
      <span id="modeBadge" class="badge">جاهز للكتابة</span>
      <button onclick="loadDir(currentPath)">تحديث</button>
      <button id="mkdirBtn" onclick="createFolder()">+ مجلد جديد</button>
      <button id="uploadBtn" class="btn-primary" onclick="document.getElementById('fileInput').click()">رفع ملفات</button>
      <input id="fileInput" type="file" multiple style="display:none" onchange="uploadFiles(this.files); this.value='';">
    </div>
  </header>

  <div id="breadcrumb" class="breadcrumb"></div>

  <div id="dropzone" class="dropzone">
    اسحب الملفات وأفلتها هنا لرفعها مباشرة إلى هذا المجلد
    <div id="progressWrap" class="progress-wrap">
      <div class="progress-bar"><div id="progressFill" class="progress-fill"></div></div>
      <div id="progressText" class="progress-text"></div>
    </div>
  </div>

  <div class="list-card" id="fileList">
    <div class="empty">جاري تحميل الملفات...</div>
  </div>
</div>

<div id="previewModal" class="modal" onclick="if(event.target===this) closeModal()">
  <div class="modal-box">
    <div class="modal-head">
      <strong id="previewTitle" style="overflow:hidden;text-overflow:ellipsis;white-space:nowrap;"></strong>
      <button onclick="closeModal()">إغلاق</button>
    </div>
    <div class="modal-body" id="previewBody"></div>
  </div>
</div>

<div id="toast" class="toast"></div>

<script>
let currentPath = '/';
let readOnly = false;

function showToast(msg) {
  const el = document.getElementById('toast');
  el.textContent = msg;
  el.style.display = 'block';
  clearTimeout(window.__t);
  window.__t = setTimeout(() => el.style.display = 'none', 2800);
}

function formatSize(bytes) {
  if (bytes < 1024) return bytes + ' B';
  const units = ['KB', 'MB', 'GB', 'TB'];
  let v = bytes / 1024, i = 0;
  while (v >= 1024 && i < units.length - 1) { v /= 1024; i++; }
  return v.toFixed(1) + ' ' + units[i];
}

function joinPath(base, name) {
  return (base === '/' ? '' : base.replace(/\/+$/, '')) + '/' + name;
}

function isPreviewable(name) {
  const ext = name.split('.').pop().toLowerCase();
  if (['jpg','jpeg','png','gif','webp','bmp'].includes(ext)) return 'img';
  if (['mp4','webm','mov','mkv'].includes(ext)) return 'video';
  if (['mp3','wav','ogg','m4a'].includes(ext)) return 'audio';
  if (['txt','json','xml','log','csv','md','kt','java','py','js','html','css'].includes(ext)) return 'text';
  return null;
}

function renderBreadcrumb(path) {
  const el = document.getElementById('breadcrumb');
  el.innerHTML = '';
  const rootBtn = document.createElement('button');
  rootBtn.textContent = 'الرئيسية';
  rootBtn.onclick = () => loadDir('/');
  el.appendChild(rootBtn);
  const parts = path.split('/').filter(Boolean);
  let acc = '';
  for (const part of parts) {
    const sep = document.createElement('span');
    sep.textContent = '/';
    sep.style.color = '#64748b';
    el.appendChild(sep);
    acc += '/' + part;
    const target = acc;
    const b = document.createElement('button');
    b.textContent = part;
    b.onclick = () => loadDir(target);
    el.appendChild(b);
  }
}

async function loadDir(path) {
  try {
    const res = await fetch('/api/list?path=' + encodeURIComponent(path));
    if (!res.ok) throw new Error('HTTP ' + res.status);
    const data = await res.json();
    currentPath = data.path;
    readOnly = !!data.readOnly;
    const badge = document.getElementById('modeBadge');
    badge.textContent = readOnly ? 'وضع القراءة فقط' : 'قراءة وكتابة';
    badge.className = 'badge' + (readOnly ? ' readonly' : '');
    document.getElementById('mkdirBtn').style.display = readOnly ? 'none' : '';
    document.getElementById('uploadBtn').style.display = readOnly ? 'none' : '';
    document.getElementById('dropzone').style.display = readOnly ? 'none' : '';
    renderBreadcrumb(currentPath);

    const list = document.getElementById('fileList');
    list.innerHTML = '';
    if (!data.items || data.items.length === 0) {
      list.innerHTML = '<div class="empty">هذا المجلد فارغ</div>';
      return;
    }

    for (const item of data.items) {
      const fullPath = joinPath(currentPath, item.name);
      const row = document.createElement('div');
      row.className = 'row';

      const nameCell = document.createElement('div');
      nameCell.className = 'name-cell';
      const icon = document.createElement('span');
      icon.className = 'icon';
      icon.textContent = item.isDir ? '📁' : '📄';
      const nameSpan = document.createElement('span');
      nameSpan.className = 'name';
      nameSpan.textContent = item.name;
      nameCell.appendChild(icon);
      nameCell.appendChild(nameSpan);
      nameCell.onclick = () => {
        if (item.isDir) loadDir(fullPath);
        else {
          const p = isPreviewable(item.name);
          if (p) openPreview(item.name, fullPath, p);
          else window.location.href = '/download?path=' + encodeURIComponent(fullPath);
        }
      };

      const meta = document.createElement('div');
      meta.className = 'meta';
      meta.textContent = item.isDir ? 'مجلد' : formatSize(item.size);

      const act = document.createElement('div');
      act.className = 'row-actions';
      if (!item.isDir) {
        const p = isPreviewable(item.name);
        if (p) {
          const prev = document.createElement('button');
          prev.textContent = 'معاينة';
          prev.onclick = () => openPreview(item.name, fullPath, p);
          act.appendChild(prev);
        }
        const dl = document.createElement('a');
        dl.className = 'btn btn-primary';
        dl.href = '/download?path=' + encodeURIComponent(fullPath);
        dl.textContent = 'تنزيل';
        act.appendChild(dl);
      }
      if (!readOnly) {
        const ren = document.createElement('button');
        ren.textContent = 'إعادة تسمية';
        ren.onclick = () => renameItem(fullPath, item.name);
        act.appendChild(ren);
        const del = document.createElement('button');
        del.className = 'btn-danger';
        del.textContent = 'حذف';
        del.onclick = () => deleteItem(fullPath, item.name);
        act.appendChild(del);
      }

      row.appendChild(nameCell);
      row.appendChild(meta);
      row.appendChild(act);
      list.appendChild(row);
    }
  } catch (e) {
    showToast('تعذر تحميل المجلد: ' + e.message);
  }
}

async function openPreview(name, fullPath, type) {
  const modal = document.getElementById('previewModal');
  const body = document.getElementById('previewBody');
  document.getElementById('previewTitle').textContent = name;
  body.innerHTML = '';
  const url = '/preview?path=' + encodeURIComponent(fullPath);
  if (type === 'img') {
    const img = document.createElement('img');
    img.src = url;
    body.appendChild(img);
  } else if (type === 'video') {
    const vid = document.createElement('video');
    vid.src = url; vid.controls = true; vid.autoplay = false;
    body.appendChild(vid);
  } else if (type === 'audio') {
    const aud = document.createElement('audio');
    aud.src = url; aud.controls = true; aud.style.width = '100%';
    body.appendChild(aud);
  } else if (type === 'text') {
    const res = await fetch(url);
    const txt = await res.text();
    const pre = document.createElement('pre');
    pre.textContent = txt.slice(0, 100000);
    body.appendChild(pre);
  }
  modal.classList.add('open');
}

function closeModal() {
  document.getElementById('previewModal').classList.remove('open');
  document.getElementById('previewBody').innerHTML = '';
}

async function uploadFiles(files) {
  if (!files || files.length === 0 || readOnly) return;
  const wrap = document.getElementById('progressWrap');
  const fill = document.getElementById('progressFill');
  const text = document.getElementById('progressText');
  wrap.style.display = 'block';

  for (let i = 0; i < files.length; i++) {
    const file = files[i];
    await new Promise((resolve, reject) => {
      const xhr = new XMLHttpRequest();
      xhr.open('POST', '/api/upload?path=' + encodeURIComponent(currentPath), true);
      xhr.setRequestHeader('X-Filename', encodeURIComponent(file.name));
      xhr.upload.onprogress = (ev) => {
        if (ev.lengthComputable) {
          const pct = Math.round((ev.loaded / ev.total) * 100);
          fill.style.width = pct + '%';
          text.textContent = 'جاري رفع ' + file.name + ' (' + (i + 1) + '/' + files.length + ') - ' + pct + '%';
        }
      };
      xhr.onload = () => {
        if (xhr.status >= 200 && xhr.status < 300) resolve();
        else reject(new Error('HTTP ' + xhr.status));
      };
      xhr.onerror = () => reject(new Error('Network error'));
      xhr.send(file);
    }).catch(err => showToast('فشل رفع ' + file.name + ': ' + err.message));
  }
  fill.style.width = '100%';
  text.textContent = 'تم رفع الملفات بنجاح';
  setTimeout(() => { wrap.style.display = 'none'; fill.style.width = '0%'; }, 1500);
  loadDir(currentPath);
}

async function createFolder() {
  const name = prompt('اسم المجلد الجديد:');
  if (!name || !name.trim()) return;
  const res = await fetch('/api/mkdir?path=' + encodeURIComponent(currentPath) + '&name=' + encodeURIComponent(name.trim()), { method: 'POST' });
  if (res.ok) { showToast('تم إنشاء المجلد'); loadDir(currentPath); }
  else showToast('تعذر إنشاء المجلد');
}

async function renameItem(fullPath, oldName) {
  const newName = prompt('الاسم الجديد:', oldName);
  if (!newName || !newName.trim() || newName.trim() === oldName) return;
  const res = await fetch('/api/rename?path=' + encodeURIComponent(fullPath) + '&name=' + encodeURIComponent(newName.trim()), { method: 'POST' });
  if (res.ok) { showToast('تمت إعادة التسمية'); loadDir(currentPath); }
  else showToast('تعذرت إعادة التسمية');
}

async function deleteItem(fullPath, name) {
  if (!confirm('هل تريد حذف "' + name + '"؟')) return;
  const res = await fetch('/api/delete?path=' + encodeURIComponent(fullPath), { method: 'DELETE' });
  if (res.ok) { showToast('تم الحذف'); loadDir(currentPath); }
  else showToast('تعذر الحذف');
}

const dz = document.getElementById('dropzone');
dz.addEventListener('dragover', e => { e.preventDefault(); dz.classList.add('drag'); });
dz.addEventListener('dragleave', () => dz.classList.remove('drag'));
dz.addEventListener('drop', e => {
  e.preventDefault();
  dz.classList.remove('drag');
  uploadFiles(e.dataTransfer.files);
});

loadDir('/');
</script>
</body>
</html>"""
}
