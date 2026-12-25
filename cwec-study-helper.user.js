// ==UserScript==
// @name         水企学苑 学习+考试助手 (px.cwec.org.cn)
// @namespace    https://px.cwec.org.cn/
// @version      1.2.0
// @description  自动刷课 / 反挂机弹窗 / 自动翻章 / 倍速解锁 / 后台保活 / 考试题库自动作答 / 考后自动建库
// @author       local
// @match        https://px.cwec.org.cn/*
// @match        http://px.cwec.org.cn/*
// @run-at       document-idle
// @grant        none
// ==/UserScript==

(function () {
  'use strict';

  /* ============================================================
   * 0. 基础工具
   * ============================================================ */
  const IS_TOP = (() => { try { return window.top === window.self; } catch (e) { return false; } })();
  const CFG_KEY = 'cwec_helper_cfg_v1';
  const Q_KEY = 'cwec_qbank_v1';
  const MISS_KEY = 'cwec_miss_v1';

  const DEFAULTS = {
    on: true,          // 总开关
    rate: 2,           // 倍速 1 / 1.25 / 1.5 / 1.75 / 2 / 2.5 / 3
    mute: true,        // 静音
    autoNext: true,    // 自动下一节
    killPopup: true,   // 自动点掉防挂机弹窗
    examAuto: true,    // 考试自动作答
    examSubmit: false, // 作答完自动交卷（默认关，先看命中率）
    tick: 2000
  };

  const sleep = ms => new Promise(r => setTimeout(r, ms));
  const rand = (a, b) => Math.floor(a + Math.random() * (b - a));

  function txt(el) {
    if (!el) return '';
    return (el.innerText || el.textContent || '').replace(/\u00a0/g, ' ').trim();
  }
  function visible(el) {
    if (!el || !el.getClientRects) return false;
    const r = el.getBoundingClientRect();
    if (r.width < 2 || r.height < 2) return false;
    const s = getComputedStyle(el);
    return s.display !== 'none' && s.visibility !== 'hidden' && s.opacity !== '0';
  }
  function loadCfg() {
    try { return Object.assign({}, DEFAULTS, JSON.parse(localStorage.getItem(CFG_KEY) || '{}')); }
    catch (e) { return Object.assign({}, DEFAULTS); }
  }
  function saveCfg() { try { localStorage.setItem(CFG_KEY, JSON.stringify(cfg)); } catch (e) {} }
  let cfg = loadCfg();
  let lastNext = 0;
  let lastLog = [];
  let examRan = false;
  let missList = [];

  function log(msg, kind) {
    const line = '[' + new Date().toLocaleTimeString() + '] ' + msg;
    console.log('%c[助手]', 'color:#0ea5e9', line);
    lastLog.push({ line, kind: kind || 'info' });
    if (lastLog.length > 40) lastLog.shift();
    if (IS_TOP && panel.logBox) renderLog();
  }
  function renderLog() {
    if (!panel.logBox) return;
    panel.logBox.innerHTML = lastLog.slice(-8).map(x => {
      const c = x.kind === 'ok' ? '#16a34a' : x.kind === 'warn' ? '#dc2626' : '#334155';
      return '<div style="color:' + c + '">' + x.line.replace(/</g, '&lt;') + '</div>';
    }).join('');
    panel.logBox.scrollTop = panel.logBox.scrollHeight;
  }

  /* ============================================================
   * 1. 倍速解锁：覆盖 playbackRate setter
   * ============================================================ */
  let ratePatched = false;
  function patchPrototype() {
    if (ratePatched) return;
    try {
      const proto = HTMLMediaElement.prototype;
      const d = Object.getOwnPropertyDescriptor(proto, 'playbackRate');
      if (!d || typeof d.set !== 'function') return;
      Object.defineProperty(proto, 'playbackRate', {
        configurable: true,
        enumerable: true,
        get() { return d.get.call(this); },
        set(v) {
          // 平台想改回 1 倍？直接吞掉，写我们的值
          d.set.call(this, cfg.rate || 1);
        }
      });
      ratePatched = true;
    } catch (e) { /* ignore */ }
  }
  function applyRate() {
    document.querySelectorAll('video').forEach(v => {
      try { v.playbackRate = cfg.rate; } catch (e) {}
    });
  }

  /* ============================================================
   * 2. 反挂机：抹掉 hidden / visibilityState，拦掉暂停相关事件
   * ============================================================ */
  function cloakVisibility() {
    try {
      ['hidden', 'webkitHidden', 'mozHidden', 'msHidden'].forEach(p => {
        try { Object.defineProperty(document, p, { configurable: true, get: () => false }); } catch (e) {}
      });
      ['visibilityState', 'webkitVisibilityState'].forEach(p => {
        try { Object.defineProperty(document, p, { configurable: true, get: () => 'visible' }); } catch (e) {}
      });
      try { document.hasFocus = () => true; } catch (e) {}
      ['visibilitychange', 'webkitvisibilitychange', 'blur', 'pagehide', 'freeze']
        .forEach(ev => document.addEventListener(ev, e => e.stopImmediatePropagation(), true));
      window.addEventListener('blur', e => e.stopImmediatePropagation(), true);
      // 有些平台监听 document.onvisibilitychange 赋值
      try { document.onvisibilitychange = null; } catch (e) {}
    } catch (e) {}
  }

  /* ============================================================
   * 3. 后台保活：用 Web Worker 计时，绕过后台标签 setInterval 节流
   * ============================================================ */
  function bgInterval(fn, ms) {
    try {
      const src = 'let t=null;onmessage=function(e){if(e.data==="s"){clearInterval(t);t=setInterval(function(){postMessage(1)},' + ms + ')}else{clearInterval(t)}}';
      const w = new Worker(URL.createObjectURL(new Blob([src], { type: 'text/javascript' })));
      w.onmessage = fn;
      w.postMessage('s');
      return { stop() { try { w.postMessage('p'); w.terminate(); } catch (e) {} } };
    } catch (e) {
      const t = setInterval(fn, ms);
      return { stop() { clearInterval(t); } };
    }
  }

  /* ============================================================
   * 4. 视频主循环
   * ============================================================ */
  function findVideos() {
    return [...document.querySelectorAll('video')].filter(v => v.readyState >= 0);
  }

  const NEXT_TEXTS = ['下一节', '下一章', '下一个视频', '下一讲', '下一步', '继续学习', '继续观看', '开始学习', '去学习', '进入下一节', '下一个', '继续播放'];
  const OK_TEXTS = ['继续学习', '继续观看', '继续播放', '我知道了', '知道了', '好的', '确定', '确认', '继续', '跳过', '是'];
  const DANGER = ['退出', '删除', '取消', '交卷', '结束考试', '注销', '重新开始'];

  function popupKiller() {
    if (!cfg.on || !cfg.killPopup) return;
    // 只在真的存在弹层的时候动手，避免误点页面上的普通按钮
    const layer = document.querySelector(
      '.layui-layer, .el-dialog, .el-message-box, .ant-modal, .modal, .van-dialog, ' +
      '[class*="dialog"], [class*="popup"], [class*="modal"], [class*="mask"]'
    );
    if (!layer) return;
    const btns = layer.querySelectorAll('button, a, .layui-layer-btn0, .el-button, .ant-btn, span, div');
    btns.forEach(b => {
      if (!visible(b)) return;
      const t = txt(b);
      if (!t || t.length > 8) return;
      if (DANGER.some(d => t.includes(d))) return;
      if (OK_TEXTS.includes(t)) {
        log('点掉弹窗: ' + t);
        b.click();
      }
    });
  }

  function nextClicker() {
    if (!cfg.on || !cfg.autoNext) return;
    const now = Date.now();
    if (now - lastNext < 15000) return;

    const vids = findVideos();
    const ended = vids.length
      ? vids.every(v => v.ended || (v.duration && v.currentTime >= v.duration - 2))
      : false;
    // 有视频在播（含 iframe 播放器）就不要乱点
    const inFrame = [...document.querySelectorAll('iframe')]
      .some(f => /play|player|video|course|study/i.test(f.src || ''));
    if (vids.length ? !ended : inFrame) return;

    const cand = [...document.querySelectorAll('button, a, li, .btn, [class*="btn"], [class*="next"], div, span')].find(el => {
      if (!visible(el)) return false;
      const t = txt(el);
      if (!t || t.length > 10) return false;
      if (!NEXT_TEXTS.includes(t)) return false;
      if (el.disabled) return false;
      if (/disabled|is-disabled|layui-btn-disabled/.test(el.className || '')) return false;
      // div/span 只认带按钮语义的，避免点到正文
      if ((el.tagName === 'DIV' || el.tagName === 'SPAN') && !/btn|button|next|link/i.test(el.className || '')) return false;
      return true;
    });
    if (cand) {
      lastNext = now;
      log('自动翻章: ' + txt(cand));
      cand.click();
    }
  }

  function loop() {
    if (!cfg.on) return;
    const vids = findVideos();
    vids.forEach(v => {
      try {
        v.muted = cfg.mute;
        if (v.playbackRate !== cfg.rate) v.playbackRate = cfg.rate;
        if (v.paused && !v.ended) v.play().catch(() => {});
        if (!v.paused && v.readyState >= 2) {
          if (v.currentTime === v.__lastPos) v.__stuck = (v.__stuck || 0) + 1;
          else v.__stuck = 0;
          if (v.__stuck >= 3) {                 // 连续 3 个 tick 卡死 -> 轻推
            v.currentTime = Math.min(v.currentTime + 0.5, (v.duration || v.currentTime + 1) - 0.2);
            v.__stuck = 0;
          }
          v.__lastPos = v.currentTime;
        }
      } catch (e) {}
    });
    popupKiller();
    nextClicker();
    tryExam();
    if (IS_TOP) updateStatus(vids);
  }

  /* ============================================================
   * 5. 考试模块
   * ============================================================ */
  function norm(s) {
    return (s || '')
      .replace(/[\s\u3000]+/g, '')
      .replace(/[０-９]/g, c => String.fromCharCode(c.charCodeAt(0) - 0xFEE0))
      .replace(/[Ａ-Ｚａ-ｚ]/g, c => String.fromCharCode(c.charCodeAt(0) - 0xFEE0))
      .replace(/^\d+\s*[.、．)）]\s*/, '')
      .replace(/^[（(【\[]?\s*(单选题|多选题|判断题|不定项选择题|不定项|选择题|判断题)\s*[)）】\]]?\s*/, '')
      .replace(/[（(]\s*\d+(\.\d+)?\s*分\s*[)）]/g, '')
      .replace(/[，。、；：？！“”‘’（）《》【】\-—_,.;:?!"'()\[\]{}<>~`·|/\\]/g, '')
      .toLowerCase();
  }
  function h32(s) { let h = 5381; for (let i = 0; i < s.length; i++) h = ((h << 5) + h + s.charCodeAt(i)) >>> 0; return h; }
  function h32b(s) { let h = 52711; for (let i = s.length - 1; i >= 0; i--) h = ((h * 33) ^ s.charCodeAt(i)) >>> 0; return h; }
  function qkey(s) { return h32(s).toString(36) + h32b(s).toString(36) + s.length.toString(36); }

  function loadBank() {
    try { return JSON.parse(localStorage.getItem(Q_KEY) || '{}'); } catch (e) { return {}; }
  }
  function saveBank(b) {
    try { localStorage.setItem(Q_KEY, JSON.stringify(b)); return true; }
    catch (e) { log('题库写入失败（可能超 5MB）: ' + e.message, 'warn'); return false; }
  }

  function lca(a, b) {
    const set = new Set();
    let n = a;
    while (n) { set.add(n); n = n.parentElement; }
    n = b;
    while (n) { if (set.has(n)) return n; n = n.parentElement; }
    return document.body;
  }
  function optText(inp) {
    const lab = inp.closest('label') || inp.parentElement;
    let s = txt(lab).replace(/\s+/g, ' ');
    if (!s || s.length > 150) s = (inp.value || '').replace(/\s+/g, ' ');
    return s.replace(/^[A-Da-d]\s*[.、．)）:：]\s*/, '').trim();
  }

  function collectQuestions() {
    const inputs = [...document.querySelectorAll('input[type="radio"], input[type="checkbox"]')]
      .filter(i => i.getClientRects().length > 0);
    if (!inputs.length) return [];

    const groups = [];
    const byName = new Map();
    const hostIdx = new Map();
    let hid = 0;

    inputs.forEach(inp => {
      let k = inp.name;
      if (!k) {
        let host = inp;
        for (let i = 0; i < 3 && host.parentElement; i++) host = host.parentElement;
        if (!hostIdx.has(host)) hostIdx.set(host, 'h' + (hid++));
        k = hostIdx.get(host);
      }
      if (!byName.has(k)) { byName.set(k, []); groups.push(byName.get(k)); }
      byName.get(k).push(inp);
    });

    return groups.map(list => {
      let box = list[0];
      list.forEach(i => { box = lca(box, i); });
      const opts = list.map(optText);
      for (let i = 0; i < 5 && box.parentElement; i++) {
        const t = txt(box);
        if (opts.every(o => o && t.includes(o))) break;
        box = box.parentElement;
      }
      let full = txt(box).replace(/\s+/g, ' ');
      full = full.split(/正确答案|参考答案|答案解析|答案[:：]/)[0];
      let stem = full;
      const first = opts.find(o => o && o.length > 0);
      if (first) {
        const idx = full.indexOf(first);
        if (idx > 0) stem = full.slice(0, idx);
      }
      return { box, inputs: list, opts: opts.map(o => o.slice(0, 80)), stem: stem.trim() };
    }).filter(q => q.stem.length >= 4);
  }

  function ensureChecked(inp) {
    if (inp.checked) return true;
    inp.click();
    if (inp.checked) return true;
    const lab = inp.closest('label');
    if (lab) { lab.click(); if (inp.checked) return true; }
    const wrap = inp.parentElement;
    if (wrap) { wrap.click(); }
    return inp.checked;
  }

  async function runExam() {
    const qs = collectQuestions();
    if (!qs.length) { log('本页未识别到题目', 'warn'); return; }
    const bank = loadBank();
    let hit = 0, miss = 0;
    missList = [];
    log('开始作答，共识别 ' + qs.length + ' 题，题库 ' + Object.keys(bank).length + ' 条');

    for (const q of qs) {
      const rec = bank[qkey(norm(q.stem))];
      if (rec && rec.ans && rec.ans.length) {
        for (const i of rec.ans) {
          const inp = q.inputs[i];
          if (inp) ensureChecked(inp);
          await sleep(rand(180, 520));
        }
        hit++;
        q.box.style.outline = '2px solid #22c55e';
      } else {
        miss++;
        missList.push({ stem: q.stem, opts: q.opts });
        q.box.style.outline = '2px solid #ef4444';
      }
      await sleep(rand(280, 900));
    }

    log('作答完成：命中 ' + hit + ' / 未命中 ' + miss, miss ? 'warn' : 'ok');
    if (miss) {
      try { localStorage.setItem(MISS_KEY, JSON.stringify(missList)); } catch (e) {}
      log('未命中题干已暂存，可在面板导出后人工补库', 'warn');
    }

    if (cfg.examSubmit && miss === 0) {
      await sleep(rand(60000, 150000));
      submitExam();
    } else if (cfg.examSubmit) {
      log('有未命中题目，已跳过自动交卷', 'warn');
    }
    if (IS_TOP) updateStatus(findVideos());
  }

  function submitExam() {
    const btn = [...document.querySelectorAll('button, a, div, span')].find(el => {
      if (!visible(el)) return false;
      const t = txt(el).replace(/\s+/g, '');
      return t.length <= 6 && /^(交卷|提交试卷|提交答卷|提交|确认交卷)$/.test(t);
    });
    if (!btn) { log('没找到交卷按钮', 'warn'); return; }
    log('点击交卷', 'warn');
    btn.click();
    setTimeout(() => {
      const ok = [...document.querySelectorAll('button, .layui-layer-btn0, .el-button, .ant-btn, span, div')].find(el => {
        if (!visible(el)) return false;
        const t = txt(el).trim();
        return t.length <= 4 && ['确定', '确认', '是', '交卷'].includes(t);
      });
      if (ok) ok.click();
    }, rand(1200, 2600));
  }

  function tryExam() {
    if (!cfg.on || !cfg.examAuto || examRan) return;
    const n = document.querySelectorAll('input[type=radio], input[type=checkbox]').length;
    if (n < 3) return;
    const hint = /交卷|提交试卷|答题卡|剩余时间|单选题|多选题/.test(txt(document.body).slice(0, 20000));
    if (!hint) return;
    examRan = true;
    runExam();
  }

  /* ============================================================
   * 6. 考后建库：从结果页抓「题干 + 正确答案」
   * ============================================================ */
  function harvestResult() {
    const marks = [...document.querySelectorAll('span, div, em, i, b, strong, p, label, td')]
      .filter(el => /^(正确答案|参考答案|答案)[:：]?$/.test(txt(el).replace(/\s+/g, '')) && visible(el));
    if (!marks.length) return 0;

    const bank = loadBank();
    let added = 0;

    marks.forEach(m => {
      let box = m;
      for (let i = 0; i < 6 && box.parentElement; i++) {
        box = box.parentElement;
        if (/[A-Da-d]\s*[.、．]/.test(txt(box)) && txt(box).length > 15) break;
      }
      const full = txt(box).replace(/\s+/g, ' ');
      const head = full.split(/正确答案|参考答案|答案[:：]/)[0];
      const stem = head.replace(/^\s*\d+\s*[.、．]/, '').replace(/^[（(【\[]?\s*(单选题|多选题|判断题|不定项选择题|不定项)\s*[)）】\]]?\s*/, '').trim();
      if (stem.length < 4) return;

      let ansArea = txt(m.parentElement).replace(/^(正确答案|参考答案|答案)[:：]?/, '').trim();
      if (!ansArea) ansArea = txt(m).replace(/^(正确答案|参考答案|答案)[:：]?/, '').trim();

      const labels = (full.match(/[A-Da-d]\s*[.、．]\s*[^\sA-D]{1,40}/g) || []).map(s => s.replace(/^[A-Da-d]\s*[.、．]\s*/, '').trim());
      let ans = [];
      const letters = ansArea.match(/[A-Da-d]/g);
      if (letters && letters.length && letters.length <= labels.length + 1) {
        ans = [...new Set(letters.map(l => 'ABCD'.indexOf(l.toUpperCase())))].filter(i => i >= 0);
      } else if (/^(正确|对|是|√|✓|T)/.test(ansArea)) {
        const i = labels.findIndex(l => /^(正确|对|是|√|✓)/.test(l));
        ans = [i >= 0 ? i : 0];
      } else if (/^(错误|错|否|×|✗|F)/.test(ansArea)) {
        const i = labels.findIndex(l => /^(错误|错|否|×|✗)/.test(l));
        ans = [i >= 0 ? i : 1];
      } else {
        const i = labels.findIndex(l => l && ansArea.includes(l));
        if (i >= 0) ans = [i];
      }
      if (!ans.length) return;

      const k = qkey(norm(stem));
      if (!bank[k]) added++;
      bank[k] = { ans, stem: stem.slice(0, 200), ts: Date.now() };
    });

    saveBank(bank);
    log('建库：新增 ' + added + ' 题，题库共 ' + Object.keys(bank).length + ' 条', 'ok');
    return added;
  }

  /* ============================================================
   * 7. UI 面板
   * ============================================================ */
  const panel = { root: null, logBox: null, status: null };

  function buildPanel() {
    if (!IS_TOP || panel.root) return;
    const r = document.createElement('div');
    r.id = 'cwec-helper-panel';
    r.style.cssText = [
      'position:fixed', 'right:14px', 'bottom:14px', 'z-index:2147483000',
      'width:268px', 'background:#fff', 'border:1px solid #cbd5e1', 'border-radius:10px',
      'box-shadow:0 8px 28px rgba(15,23,42,.18)', 'font:12px/1.55 -apple-system,"Microsoft YaHei",sans-serif',
      'color:#0f172a', 'overflow:hidden', 'user-select:none'
    ].join(';');

    r.innerHTML = [
      '<div id="cw-hd" style="display:flex;align-items:center;justify-content:space-between;padding:7px 10px;background:linear-gradient(90deg,#0ea5e9,#2563eb);color:#fff;cursor:move">',
      '  <span style="font-weight:600">学习+考试助手</span>',
      '  <span id="cw-fold" style="cursor:pointer;padding:0 4px">—</span>',
      '</div>',
      '<div id="cw-bd" style="padding:8px 10px">',
      '  <div id="cw-status" style="color:#334155;margin-bottom:6px">就绪</div>',
      '  <div style="display:grid;grid-template-columns:1fr 1fr;gap:4px 8px;margin-bottom:6px">',
      '    <label><input type="checkbox" id="cw-on"> 助手开启</label>',
      '    <label><input type="checkbox" id="cw-mute"> 静音</label>',
      '    <label><input type="checkbox" id="cw-next"> 自动翻章</label>',
      '    <label><input type="checkbox" id="cw-pop"> 清弹窗</label>',
      '    <label><input type="checkbox" id="cw-exam"> 考试作答</label>',
      '    <label><input type="checkbox" id="cw-submit"> 自动交卷</label>',
      '  </div>',
      '  <div style="display:flex;align-items:center;gap:6px;margin-bottom:6px">',
      '    <span>倍速</span>',
      '    <select id="cw-rate" style="flex:1;padding:2px 4px;border:1px solid #cbd5e1;border-radius:5px">',
      ['1', '1.25', '1.5', '1.75', '2', '2.5', '3'].map(v => '<option value="' + v + '">' + v + 'x</option>').join(''),
      '    </select>',
      '  </div>',
      '  <div style="display:flex;gap:4px;margin-bottom:6px">',
      '    <button id="cw-run" style="flex:1;padding:4px 0;border:0;border-radius:5px;background:#0ea5e9;color:#fff;cursor:pointer">立即作答</button>',
      '    <button id="cw-harvest" style="flex:1;padding:4px 0;border:0;border-radius:5px;background:#16a34a;color:#fff;cursor:pointer">考后建库</button>',
      '  </div>',
      '  <div style="display:flex;gap:4px;margin-bottom:6px">',
      '    <button id="cw-exp" style="flex:1;padding:4px 0;border:1px solid #cbd5e1;border-radius:5px;background:#f8fafc;cursor:pointer">导出题库</button>',
      '    <button id="cw-imp" style="flex:1;padding:4px 0;border:1px solid #cbd5e1;border-radius:5px;background:#f8fafc;cursor:pointer">导入题库</button>',
      '  </div>',
      '  <div id="cw-log" style="height:86px;overflow:auto;background:#f8fafc;border:1px solid #e2e8f0;border-radius:6px;padding:4px 6px;font-family:Consolas,monospace;font-size:11px"></div>',
      '</div>'
    ].join('');

    document.documentElement.appendChild(r);
    panel.root = r;
    panel.logBox = r.querySelector('#cw-log');
    panel.status = r.querySelector('#cw-status');

    // 状态回填
    r.querySelector('#cw-on').checked = cfg.on;
    r.querySelector('#cw-mute').checked = cfg.mute;
    r.querySelector('#cw-next').checked = cfg.autoNext;
    r.querySelector('#cw-pop').checked = cfg.killPopup;
    r.querySelector('#cw-exam').checked = cfg.examAuto;
    r.querySelector('#cw-submit').checked = cfg.examSubmit;
    r.querySelector('#cw-rate').value = String(cfg.rate);

    const bind = (id, key, cast) => {
      r.querySelector(id).addEventListener('change', e => {
        cfg[key] = cast ? cast(e.target) : e.target.checked;
        saveCfg();
        if (key === 'rate') { patchPrototype(); applyRate(); }
        log(key + ' = ' + cfg[key]);
      });
    };
    bind('#cw-on', 'on');
    bind('#cw-mute', 'mute');
    bind('#cw-next', 'autoNext');
    bind('#cw-pop', 'killPopup');
    bind('#cw-exam', 'examAuto');
    bind('#cw-submit', 'examSubmit');
    r.querySelector('#cw-rate').addEventListener('change', e => {
      cfg.rate = parseFloat(e.target.value);
      saveCfg(); patchPrototype(); applyRate();
      log('rate = ' + cfg.rate);
    });

    r.querySelector('#cw-run').addEventListener('click', () => { examRan = false; runExam(); });
    r.querySelector('#cw-harvest').addEventListener('click', () => harvestResult());
    r.querySelector('#cw-exp').addEventListener('click', () => {
      const bank = loadBank();
      const miss = (() => { try { return JSON.parse(localStorage.getItem(MISS_KEY) || '[]'); } catch (e) { return []; } })();
      const data = { bank, miss, exportedAt: new Date().toISOString() };
      const blob = new Blob([JSON.stringify(data, null, 1)], { type: 'application/json' });
      const a = document.createElement('a');
      a.href = URL.createObjectURL(blob);
      a.download = 'cwec_qbank_' + Date.now() + '.json';
      a.click();
      log('已导出：' + Object.keys(bank).length + ' 题 / 未命中 ' + miss.length);
    });
    r.querySelector('#cw-imp').addEventListener('click', () => {
      const inp = document.createElement('input');
      inp.type = 'file'; inp.accept = '.json';
      inp.onchange = () => {
        const f = inp.files[0]; if (!f) return;
        const fr = new FileReader();
        fr.onload = () => {
          try {
            const d = JSON.parse(fr.result);
            const merged = Object.assign(loadBank(), d.bank || d);
            saveBank(merged);
            log('导入完成，题库 ' + Object.keys(merged).length + ' 条', 'ok');
          } catch (e) { log('导入失败: ' + e.message, 'warn'); }
        };
        fr.readAsText(f);
      };
      inp.click();
    });

    // 折叠 + 拖动
    const bd = r.querySelector('#cw-bd');
    r.querySelector('#cw-fold').addEventListener('click', () => {
      bd.style.display = bd.style.display === 'none' ? 'block' : 'none';
    });
    let dx = 0, dy = 0, drag = false;
    r.querySelector('#cw-hd').addEventListener('mousedown', e => {
      drag = true; dx = e.clientX - r.offsetLeft; dy = e.clientY - r.offsetTop; e.preventDefault();
    });
    document.addEventListener('mousemove', e => {
      if (!drag) return;
      r.style.left = Math.max(0, e.clientX - dx) + 'px';
      r.style.top = Math.max(0, e.clientY - dy) + 'px';
      r.style.right = 'auto'; r.style.bottom = 'auto';
    });
    document.addEventListener('mouseup', () => { drag = false; });

    renderLog();
  }

  function updateStatus(vids) {
    if (!panel.status) return;
    const v = vids[0];
    let s;
    if (v && v.duration) {
      const pct = Math.min(100, (v.currentTime / v.duration) * 100).toFixed(1);
      s = '视频 ' + vids.length + ' 个 | 进度 ' + pct + '% | ' + cfg.rate + 'x | ' + (v.paused ? '暂停' : '播放中');
    } else if (vids.length) {
      s = '视频 ' + vids.length + ' 个 | 等待加载';
    } else {
      s = '无视频（列表/考试页）| 题库 ' + Object.keys(loadBank()).length + ' 条';
    }
    panel.status.textContent = s;
  }

  /* ============================================================
   * 8. 启动
   * ============================================================ */
  function boot() {
    patchPrototype();
    cloakVisibility();
    if (IS_TOP) buildPanel();
    applyRate();

    const t = bgInterval(loop, cfg.tick);
    // 每 30 tick 重打一次补丁，防止页面后加载覆盖
    let n = 0;
    setInterval(() => { if (++n % 15 === 0) { patchPrototype(); applyRate(); } }, 1000);

    // 路由变化（SPA）重新初始化考试状态
    let lastHref = location.href;
    setInterval(() => {
      if (location.href !== lastHref) {
        lastHref = location.href;
        examRan = false;
        log('页面切换: ' + location.pathname);
        setTimeout(() => { if (/result|score|analysis|解析/i.test(location.href)) harvestResult(); }, 2500);
      }
    }, 1500);

    if (/result|score|analysis/i.test(location.href)) {
      setTimeout(() => harvestResult(), 3000);
    }

    log('已启动 v1.2.0 | ' + (IS_TOP ? 'top' : 'frame') + ' | rate=' + cfg.rate);
  }

  if (document.body) boot();
  else window.addEventListener('DOMContentLoaded', boot, { once: true });
})();
