/**
 * Google Apps Script — бесплатная общая база «Ячейки» для DnsFlow (Android + iPhone/PWA, 0 ₽).
 *
 * Как работает:
 * 1) Данные хранятся в двух листах этой Google-таблицы: `placements` и `cells`.
 *    Таблицу можно открыть на ПК в браузере, искать и править как обычный Excel.
 * 2) Чтение (`GET ?action=snapshot`) возвращает свежие данные сразу (~1–2 сек), без 15-мин задержки.
 * 3) Запись (`POST`, action: "upsert_batch") принимает пачку изменений с телефона/PWA и сливает по
 *    `remote_key` с правилом Last-Write-Wins (выигрывает более свежий `updated_at`, удаления через `deleted=true`).
 * 4) Опционально можно задать общий ключ магазина `STORE_KEY` в Project Settings -> Script Properties,
 *    чтобы чужие запросы не могли писать в вашу таблицу.
 * 5) Опционально GitHub Actions может раз в 15 минут зеркалировать `?action=snapshot` в `cells_snapshot.json`
 *    (быстрый старт и работа без VPN в РФ).
 */

const SHEET_PLACEMENTS = 'placements';
const SHEET_CELLS = 'cells';
const SHEET_ACCEPTANCES = 'acceptances';
const SHEET_ACC_PLACES = 'acceptance_places';
const SHEET_RATE = 'rate_limit';
const MIN_INTERVAL_MS = 800;

const PLACEMENT_HEADERS = [
  'remote_key', 'product_key', 'product_code', 'ean', 'product_name',
  'cell_code', 'zone', 'kind', 'qty', 'not_in_cell',
  'note', 'updated_by', 'updated_at', 'deleted', 'device_id'
];

const CELL_HEADERS = ['code', 'zone', 'label', 'created_at'];

const ACCEPTANCE_HEADERS = [
  'uid', 'title', 'created_at', 'finished_at', 'place_count', 'ean_count',
  'problem_count', 'verified_count', 'split_parts', 'participants',
  'updated_by', 'updated_at', 'deleted', 'device_id'
];

const ACC_PLACE_HEADERS = [
  'uid', 'raw', 'format', 'position', 'ean', 'ean_format', 'mark_code',
  'pieces', 'extra_eans', 'scanned_at', 'scanned_by', 'problem',
  'problem_note', 'problem_resolved', 'comment', 'verified', 'part',
  'deleted', 'updated_at', 'product_code', 'product_name'
];

function getOrCreateSheet(name, headers) {
  const ss = SpreadsheetApp.getActiveSpreadsheet();
  let sh = ss.getSheetByName(name);
  if (!sh) {
    sh = ss.insertSheet(name);
    if (headers && headers.length) sh.appendRow(headers);
  }
  return sh;
}

function getStoreKey() {
  try {
    return String(PropertiesService.getScriptProperties().getProperty('STORE_KEY') || '').trim();
  } catch (_) {
    return '';
  }
}

function verifyKey(provided) {
  const expected = getStoreKey();
  if (!expected) return true;
  return String(provided || '').trim() === expected;
}

function toBool(v) {
  if (v === true || v === 1) return true;
  const s = String(v || '').toLowerCase().trim();
  return s === 'true' || s === '1' || s === 'yes' || s === 'да';
}

function buildSnapshot() {
  const pSheet = getOrCreateSheet(SHEET_PLACEMENTS, PLACEMENT_HEADERS);
  const cSheet = getOrCreateSheet(SHEET_CELLS, CELL_HEADERS);

  const pRows = pSheet.getDataRange().getValues();
  const placements = [];
  for (let i = 1; i < pRows.length; i++) {
    const r = pRows[i];
    const remoteKey = String(r[0] || '').trim();
    if (!remoteKey) continue;
    placements.push({
      remoteKey: remoteKey,
      productKey: String(r[1] || ''),
      productCode: String(r[2] || ''),
      ean: r[3] !== '' && r[3] != null ? String(r[3]) : null,
      productName: String(r[4] || ''),
      cellCode: r[5] !== '' && r[5] != null ? String(r[5]) : null,
      zone: String(r[6] || ''),
      kind: String(r[7] || 'PRODUCT'),
      qty: Math.max(1, Number(r[8]) || 1),
      notInCell: toBool(r[9]),
      note: String(r[10] || ''),
      updatedBy: String(r[11] || ''),
      updatedAt: Number(r[12]) || 0,
      deleted: toBool(r[13])
    });
  }

  const cRows = cSheet.getDataRange().getValues();
  const cells = [];
  for (let i = 1; i < cRows.length; i++) {
    const r = cRows[i];
    const code = String(r[0] || '').trim();
    if (!code) continue;
    cells.push({
      code: code,
      zone: String(r[1] || 'WAREHOUSE'),
      label: String(r[2] || ''),
      createdAt: Number(r[3]) || 0
    });
  }

  return {
    ok: true,
    format: 'dnsflow-cells-v1',
    exportedAt: Date.now(),
    cells: cells,
    placements: placements
  };
}

function doGet(e) {
  const params = (e && e.parameter) || {};
  const action = String(params.action || '');
  if (action === 'snapshot') {
    if (!verifyKey(params.key)) {
      return jsonResp({ ok: false, error: 'invalid_key' });
    }
    return jsonResp(buildSnapshot());
  }
  if (action === 'find') {
    if (!verifyKey(params.key)) return jsonResp({ ok: false, error: 'invalid_key' });
    const code = String(params.code || '').replace(/\D+/g, '');
    if (!code) return jsonResp({ ok: false, error: 'missing_code' });
    const snap = buildSnapshot();
    const matches = snap.placements.filter(function (p) {
      return !p.deleted && p.productCode === code;
    });
    if (String(params.format || '') === 'text') {
      return textResp(formatFindText(code, matches));
    }
    return jsonResp({ ok: true, code: code, placements: matches });
  }
  if (action === 'acceptances') {
    if (!verifyKey(params.key)) return jsonResp({ ok: false, error: 'invalid_key' });
    return jsonResp({ ok: true, format: 'dnsflow-acceptances-v1', acceptances: readAcceptances() });
  }
  if (action === 'acceptance_detail') {
    if (!verifyKey(params.key)) return jsonResp({ ok: false, error: 'invalid_key' });
    const uid = String(params.uid || '').trim();
    if (!uid) return jsonResp({ ok: false, error: 'missing_uid' });
    const summary = readAcceptances().filter(function (a) { return a.uid === uid; })[0] || null;
    if (!summary) return jsonResp({ ok: false, error: 'not_found' });
    return jsonResp({ ok: true, format: 'dnsflow-acceptances-v1', acceptance: summary, places: readAcceptancePlaces(uid) });
  }
  return jsonResp({ ok: true, service: 'DnsFlow Cells & Acceptances bridge v2' });
}

function readAcceptances() {
  const sh = getOrCreateSheet(SHEET_ACCEPTANCES, ACCEPTANCE_HEADERS);
  const rows = sh.getDataRange().getValues();
  const out = [];
  for (let i = 1; i < rows.length; i++) {
    const r = rows[i];
    const uid = String(r[0] || '').trim();
    if (!uid) continue;
    const finished = r[3] !== '' && r[3] != null && Number(r[3]) > 0 ? Number(r[3]) : null;
    out.push({
      uid: uid,
      title: String(r[1] || 'Приёмка'),
      createdAt: Number(r[2]) || 0,
      finishedAt: finished,
      placeCount: Number(r[4]) || 0,
      eanCount: Number(r[5]) || 0,
      problemCount: Number(r[6]) || 0,
      verifiedCount: Number(r[7]) || 0,
      splitParts: Number(r[8]) || 0,
      participants: String(r[9] || ''),
      updatedBy: String(r[10] || ''),
      updatedAt: Number(r[11]) || 0,
      deleted: toBool(r[12])
    });
  }
  return out;
}

function readAcceptancePlaces(targetUid) {
  const sh = getOrCreateSheet(SHEET_ACC_PLACES, ACC_PLACE_HEADERS);
  const rows = sh.getDataRange().getValues();
  const out = [];
  for (let i = 1; i < rows.length; i++) {
    const r = rows[i];
    if (String(r[0] || '').trim() !== targetUid) continue;
    const raw = String(r[1] || '');
    if (!raw) continue;
    out.push({
      uid: targetUid,
      raw: raw,
      format: String(r[2] || 'QR_CODE'),
      position: Number(r[3]) || (out.length + 1),
      ean: r[4] !== '' && r[4] != null ? String(r[4]) : null,
      eanFormat: r[5] !== '' && r[5] != null ? String(r[5]) : null,
      markCode: r[6] !== '' && r[6] != null ? String(r[6]) : null,
      pieces: Math.max(1, Number(r[7]) || 1),
      extraEans: String(r[8] || ''),
      scannedAt: Number(r[9]) || 0,
      scannedBy: String(r[10] || ''),
      problem: toBool(r[11]),
      problemNote: String(r[12] || ''),
      problemResolved: toBool(r[13]),
      comment: String(r[14] || ''),
      verified: toBool(r[15]),
      part: Number(r[16]) || 0,
      deleted: toBool(r[17]),
      updatedAt: Number(r[18]) || 0,
      productCode: String(r[19] || ''),
      productName: String(r[20] || '')
    });
  }
  return out;
}

function checkRateLimit(deviceId, now) {
  const rateSheet = getOrCreateSheet(SHEET_RATE, ['device_id', 'last_ts']);
  const rows = rateSheet.getDataRange().getValues();
  for (let i = 1; i < rows.length; i++) {
    if (String(rows[i][0]) === deviceId) {
      if (now - Number(rows[i][1]) < MIN_INTERVAL_MS) return false;
      rateSheet.getRange(i + 1, 2).setValue(now);
      return true;
    }
  }
  rateSheet.appendRow([deviceId, now]);
  return true;
}

function doPost(e) {
  const lock = LockService.getScriptLock();
  lock.waitLock(15000);
  try {
    const data = JSON.parse((e && e.postData && e.postData.contents) || '{}');
    if (!verifyKey(data.storeKey)) {
      return jsonResp({ ok: false, error: 'invalid_key' });
    }
    const action = String(data.action || '');
    const deviceId = String(data.deviceId || '').trim();
    const now = Date.now();
    if (!deviceId) return jsonResp({ ok: false, error: 'missing_device_id' });
    if (action === 'upsert_acceptance') {
      return jsonResp(handleUpsertAcceptance(data, deviceId, now));
    }
    if (action !== 'upsert_batch') {
      return jsonResp({ ok: false, error: 'unknown_action' });
    }
    if (!checkRateLimit(deviceId, now)) {
      return jsonResp({ ok: false, error: 'rate_limited' });
    }

    const incomingCells = Array.isArray(data.cells) ? data.cells : [];
    const incomingPlacements = Array.isArray(data.placements) ? data.placements : [];

    // 1) Upsert storage cells (catalog of printed labels)
    let savedCells = 0;
    if (incomingCells.length > 0) {
      const cSheet = getOrCreateSheet(SHEET_CELLS, CELL_HEADERS);
      const cRows = cSheet.getDataRange().getValues();
      const cIndex = {};
      for (let i = 1; i < cRows.length; i++) {
        const code = String(cRows[i][0] || '').trim();
        if (code) cIndex[code] = i + 1;
      }
      const cAppend = [];
      for (let i = 0; i < incomingCells.length; i++) {
        const item = incomingCells[i];
        const code = String(item.code || '').trim().toUpperCase();
        if (!code) continue;
        const rowData = [
          code,
          String(item.zone || 'WAREHOUSE'),
          String(item.label || '').slice(0, 80),
          Number(item.createdAt) || now
        ];
        if (cIndex[code]) {
          cSheet.getRange(cIndex[code], 1, 1, rowData.length).setValues([rowData]);
        } else {
          cAppend.push(rowData);
          cIndex[code] = -1;
        }
        savedCells++;
      }
      if (cAppend.length > 0) {
        cSheet.getRange(cSheet.getLastRow() + 1, 1, cAppend.length, CELL_HEADERS.length).setValues(cAppend);
      }
    }

    // 2) Upsert placements with Last-Write-Wins by updatedAt
    let savedPlacements = 0;
    let skippedOlder = 0;
    if (incomingPlacements.length > 0) {
      const pSheet = getOrCreateSheet(SHEET_PLACEMENTS, PLACEMENT_HEADERS);
      const pRows = pSheet.getDataRange().getValues();
      const pIndex = {};
      for (let i = 1; i < pRows.length; i++) {
        const rk = String(pRows[i][0] || '').trim();
        if (rk) pIndex[rk] = { rowNum: i + 1, updatedAt: Number(pRows[i][12]) || 0 };
      }
      const pAppend = [];
      const maxFuture = now + 5 * 60 * 1000;
      for (let i = 0; i < incomingPlacements.length; i++) {
        const item = incomingPlacements[i];
        const remoteKey = String(item.remoteKey || '').trim();
        if (!remoteKey) continue;
        const ts = Math.min(Number(item.updatedAt) || now, maxFuture);
        const existing = pIndex[remoteKey];
        if (existing && existing.rowNum > 0 && existing.updatedAt > ts) {
          skippedOlder++;
          continue;
        }
        const rowData = [
          remoteKey,
          String(item.productKey || ''),
          String(item.productCode || ''),
          item.ean != null ? String(item.ean) : '',
          String(item.productName || '').slice(0, 180),
          item.cellCode != null ? String(item.cellCode) : '',
          String(item.zone || ''),
          String(item.kind || 'PRODUCT'),
          Math.max(1, Number(item.qty) || 1),
          Boolean(item.notInCell),
          String(item.note || '').slice(0, 180),
          String(item.updatedBy || '').slice(0, 60),
          ts,
          Boolean(item.deleted),
          deviceId
        ];
        if (existing && existing.rowNum > 0) {
          pSheet.getRange(existing.rowNum, 1, 1, rowData.length).setValues([rowData]);
          existing.updatedAt = ts;
        } else {
          pAppend.push(rowData);
          pIndex[remoteKey] = { rowNum: -1, updatedAt: ts };
        }
        savedPlacements++;
      }
      if (pAppend.length > 0) {
        pSheet.getRange(pSheet.getLastRow() + 1, 1, pAppend.length, PLACEMENT_HEADERS.length).setValues(pAppend);
      }
    }

    return jsonResp({
      ok: true,
      savedCells: savedCells,
      savedPlacements: savedPlacements,
      skippedOlder: skippedOlder,
      serverTime: now
    });
  } catch (err) {
    return jsonResp({ ok: false, error: String(err) });
  } finally {
    lock.releaseLock();
  }
}

function handleUpsertAcceptance(data, deviceId, now) {
  const acc = data.acceptance || {};
  const uid = String(acc.uid || '').trim();
  if (!uid) return { ok: false, error: 'missing_uid' };

  const pSheet = getOrCreateSheet(SHEET_ACC_PLACES, ACC_PLACE_HEADERS);
  const incomingPlaces = Array.isArray(data.places) ? data.places : [];
  let savedPlaces = 0;

  if (incomingPlaces.length > 0) {
    const pRows = pSheet.getDataRange().getValues();
    const pIndex = {};
    for (let i = 1; i < pRows.length; i++) {
      const key = String(pRows[i][0] || '') + '|' + String(pRows[i][1] || '');
      if (pRows[i][0]) pIndex[key] = {
        rowNum: i + 1,
        updatedAt: Number(pRows[i][18]) || 0,
        verified: toBool(pRows[i][15]),
        productCode: String(pRows[i][19] || ''),
        productName: String(pRows[i][20] || '')
      };
    }
    const pAppend = [];
    for (let i = 0; i < incomingPlaces.length; i++) {
      const p = incomingPlaces[i];
      const raw = String(p.raw || '');
      if (!raw) continue;
      const key = uid + '|' + raw;
      const ts = Number(p.updatedAt) || now;
      const ver = Boolean(p.verified);
      const ex = pIndex[key];
      if (ex && ex.rowNum > 0 && ex.updatedAt > ts && (!ver || ex.verified)) {
        continue;
      }
      const incomingPCode = String(p.productCode || '').trim();
      const incomingPName = String(p.productName || '').trim().slice(0, 180);
      const keepPCode = incomingPCode || (ex ? ex.productCode : '');
      const keepPName = incomingPName || (ex ? ex.productName : '');
      const rowData = [
        uid,
        raw,
        String(p.format || 'QR_CODE'),
        Number(p.position) || 0,
        p.ean != null ? String(p.ean) : '',
        p.eanFormat != null ? String(p.eanFormat) : '',
        p.markCode != null ? String(p.markCode) : '',
        Math.max(1, Number(p.pieces) || 1),
        String(p.extraEans || ''),
        Number(p.scannedAt) || ts,
        String(p.scannedBy || '').slice(0, 60),
        Boolean(p.problem),
        String(p.problemNote || '').slice(0, 300),
        Boolean(p.problemResolved),
        String(p.comment || '').slice(0, 300),
        ver || (ex ? ex.verified : false),
        Number(p.part) || 0,
        Boolean(p.deleted),
        Math.max(ts, ex ? ex.updatedAt : 0),
        keepPCode,
        keepPName
      ];
      if (ex && ex.rowNum > 0) {
        pSheet.getRange(ex.rowNum, 1, 1, rowData.length).setValues([rowData]);
        ex.updatedAt = rowData[18];
        ex.verified = rowData[15];
        ex.productCode = keepPCode;
        ex.productName = keepPName;
      } else {
        pAppend.push(rowData);
        pIndex[key] = { rowNum: -1, updatedAt: rowData[18], verified: rowData[15], productCode: keepPCode, productName: keepPName };
      }
      savedPlaces++;
    }
    if (pAppend.length > 0) {
      pSheet.getRange(pSheet.getLastRow() + 1, 1, pAppend.length, ACC_PLACE_HEADERS.length).setValues(pAppend);
    }
  }

  // Recompute summary counts and merge participant names from ALL stored places for this uid,
  // so Android + iPhone scanning simultaneously never overwrite each other's counts or names.
  const aSheet = getOrCreateSheet(SHEET_ACCEPTANCES, ACCEPTANCE_HEADERS);
  const aRows = aSheet.getDataRange().getValues();
  let aRowNum = -1;
  let existingRow = null;
  for (let i = 1; i < aRows.length; i++) {
    if (String(aRows[i][0] || '').trim() === uid) {
      aRowNum = i + 1;
      existingRow = aRows[i];
      break;
    }
  }

  const allPlaceRows = pSheet.getDataRange().getValues();
  let placeCount = 0;
  let eanCount = 0;
  let problemCount = 0;
  let verifiedCount = 0;
  const peopleSet = {};
  function addPeople(raw) {
    String(raw || '').split(/[\n,]+/).forEach(function (n) {
      const t = n.trim();
      if (t) peopleSet[t] = true;
    });
  }
  if (existingRow) addPeople(existingRow[9]);
  addPeople(acc.participants);

  for (let i = 1; i < allPlaceRows.length; i++) {
    const r = allPlaceRows[i];
    if (String(r[0] || '').trim() !== uid) continue;
    if (toBool(r[17])) continue; // deleted
    placeCount++;
    if (String(r[4] || '').trim()) eanCount++;
    if (toBool(r[11]) && !toBool(r[13])) problemCount++;
    if (toBool(r[15])) verifiedCount++;
    addPeople(r[10]);
  }
  const mergedParticipants = Object.keys(peopleSet).join('\n').slice(0, 400);
  const finishedVal = acc.finishedAt != null && Number(acc.finishedAt) > 0
    ? Number(acc.finishedAt)
    : (existingRow && existingRow[3] !== '' && Number(existingRow[3]) > 0 ? Number(existingRow[3]) : '');
  const titleVal = String(acc.title || (existingRow ? existingRow[1] : '') || 'Приёмка').slice(0, 120);
  const createdVal = Number(acc.createdAt) || (existingRow ? Number(existingRow[2]) : 0) || now;
  const splitVal = Math.max(Number(acc.splitParts) || 0, existingRow ? (Number(existingRow[8]) || 0) : 0);

  const summaryRow = [
    uid,
    titleVal,
    createdVal,
    finishedVal,
    placeCount,
    eanCount,
    problemCount,
    verifiedCount,
    splitVal,
    mergedParticipants,
    String(acc.updatedBy || '').slice(0, 60),
    Number(acc.updatedAt) || now,
    Boolean(acc.deleted),
    deviceId
  ];
  if (aRowNum > 0) {
    aSheet.getRange(aRowNum, 1, 1, summaryRow.length).setValues([summaryRow]);
  } else {
    aSheet.appendRow(summaryRow);
  }

  return {
    ok: true,
    uid: uid,
    savedPlaces: savedPlaces,
    placeCount: placeCount,
    verifiedCount: verifiedCount,
    participants: mergedParticipants,
    serverTime: now
  };
}

function formatFindText(code, matches) {
  if (!matches || matches.length === 0) {
    return 'Код ' + code + ' — не найден в ячейках.';
  }
  const zoneMap = { WAREHOUSE: 'Склад', GLASS: 'Стекло', TENT: 'Тэнт' };
  const name = matches[0].productName || '';
  const total = matches
    .filter(function (p) { return !p.notInCell && p.kind !== 'EMPTY_BOX'; })
    .reduce(function (s, p) { return s + (Number(p.qty) || 1); }, 0);
  const lines = [];
  lines.push('Код ' + code + (total > 0 ? ' · в ячейках: ' + total + ' шт.' : ''));
  if (name) lines.push(name);
  lines.push('');
  matches.forEach(function (p) {
    if (p.notInCell) {
      lines.push('• Не хранится в ячейке');
      return;
    }
    const z = zoneMap[p.zone] || p.zone || 'Склад';
    const kind = p.kind === 'EMPTY_BOX' ? ' · коробка' : (p.kind === 'DOP_STOCK' ? ' · доп. склад' : '');
    const qty = (Number(p.qty) || 1) > 1 ? ' · ' + p.qty + ' шт.' : '';
    lines.push('• ' + z + ' · ' + p.cellCode + kind + qty);
  });
  return lines.join('\n');
}

function textResp(text) {
  return ContentService
    .createTextOutput(String(text))
    .setMimeType(ContentService.MimeType.TEXT);
}

function jsonResp(obj) {
  return ContentService
    .createTextOutput(JSON.stringify(obj))
    .setMimeType(ContentService.MimeType.JSON);
}
