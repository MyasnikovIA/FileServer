// ============================================================
// Перенос и копирование через буфер обмена
// ============================================================
//
// copySelected()   — кладёт выбранные элементы в буфер (mode='copy')
// moveSelected()   — кладёт выбранные элементы в буфер (mode='move')
// pasteClipboard() — вставляет содержимое буфера в активную панель
//
// Вставка использует существующий механизм transferBetweenContexts
// (35c-multi-db-transfer.js), который умеет копировать как в пределах
// одного сервера, так и между разными серверами (server-copy).
// ============================================================

FAR.copySelected = function () {
    return FAR._fillClipboard('copy');
};

FAR.moveSelected = function () {
    return FAR._fillClipboard('move');
};

FAR._fillClipboard = function (mode) {
    if (!FAR.ensureDb()) return;

    const side = FAR.activePanel;
    const ctx = FAR.side[side];
    if (!ctx || !ctx.db) {
        FAR.toast('Панель не подключена к БД', 'warning');
        return;
    }

    const selected = FAR.getSelectedItemsFromActivePanel();
    if (selected.length === 0) {
        FAR.toast('Ничего не выбрано', 'warning');
        return;
    }

    FAR.clipboard = {
        mode: mode,
        sourceSide: side,
        sourceDb: ctx.db,
        items: selected.map(function (s) { return s.item; })
    };

    const label = mode === 'move' ? 'Перенос' : 'Копирование';
    FAR.toast(label + ': в буфере ' + FAR.clipboard.items.length + ' элем.', 'info');
    FAR.updateClipboardInfo();
};

FAR.pasteClipboard = async function () {
    if (!FAR.ensureDb()) return;

    if (!FAR.hasClipboard()) {
        FAR.toast('Буфер пуст', 'warning');
        return;
    }

    const side = FAR.activePanel;
    const sDst = FAR.side[side];
    if (!sDst || !sDst.db) {
        FAR.toast('Целевая панель не подключена', 'warning');
        return;
    }

    const srcSide = FAR.clipboard.sourceSide;
    const sSrc = FAR.side[srcSide];
    if (!sSrc || sSrc.db !== FAR.clipboard.sourceDb) {
        FAR.toast('Буфер устарел (панель-источник была переподключена). Скопируйте заново.', 'warning');
        FAR.clearClipboard();
        return;
    }

    const mode = FAR.clipboard.mode;
    const items = FAR.clipboard.items;
    const targetPath = sDst.path || '/';

    // Проверка: нельзя переместить в ту же папку
    if (mode === 'move') {
        const srcDir = (function () {
            const p = FAR.normPath(items[0].path);
            const ls = p.lastIndexOf('/');
            return ls >= 0 ? p.substring(0, ls) : '';
        })();
        if (FAR.normPath(targetPath) === srcDir) {
            FAR.toast('Нельзя переместить в ту же папку', 'warning');
            return;
        }
    }

    // Для копирования в ту же папку — генерируем новые имена
    let itemsToTransfer = items;
    if (mode === 'copy') {
        const srcDir = (function () {
            const p = FAR.normPath(items[0].path);
            const ls = p.lastIndexOf('/');
            return ls >= 0 ? p.substring(0, ls) : '';
        })();
        if (FAR.normPath(targetPath) === srcDir) {
            itemsToTransfer = await FAR._generateCopyNames(items, targetPath, side);
        }
    }

    await FAR.transferBetweenContexts(sSrc, sDst, itemsToTransfer, targetPath, mode);

    // После успешной вставки буфер очищаем
    FAR.clearClipboard();
    FAR.updateClipboardInfo();
};

/**
 * Генерирует новые имена для копирования в ту же папку:
 * "file.txt" → "file (copy).txt" → "file (copy 2).txt" ...
 * Возвращает новые элементы (копии объектов с изменённым name/path).
 */
FAR._generateCopyNames = async function (items, targetPath, side) {
    const result = [];
    const targetNorm = FAR.normPath(targetPath);

    // Получаем список существующих имён в целевой папке
    let existingNames = new Set();
    try {
        const children = await FAR.listDirFromSide(side, targetNorm, { includeDocs: false });
        for (const c of children) existingNames.add(c.name);
    } catch (e) {
        // если не удалось — работаем без проверки
    }

    for (const item of items) {
        const oldName = item.name;
        const dot = oldName.lastIndexOf('.');
        const base = dot > 0 ? oldName.substring(0, dot) : oldName;
        const ext  = dot > 0 ? oldName.substring(dot) : '';

        let newName = base + ' (copy)' + ext;
        let counter = 1;
        while (existingNames.has(newName)) {
            counter++;
            newName = base + ' (copy ' + counter + ')' + ext;
        }
        existingNames.add(newName);

        const newItem = Object.assign({}, item);
        newItem.name = newName;
        const dir = targetNorm ? targetNorm + '/' : '';
        newItem.path = dir + newName;
        result.push(newItem);
    }
    return result;
};

// ============================================================
// Информация о буфере в статус-баре
// ============================================================

FAR.updateClipboardInfo = function () {
    const el = document.getElementById('clipboardInfo');
    if (!el) return;
    if (!FAR.hasClipboard()) {
        el.textContent = '';
        return;
    }
    const mode = FAR.clipboard.mode === 'move' ? 'перенос' : 'копирование';
    el.textContent = '📋 В буфере: ' + FAR.clipboard.items.length + ' элем. (' + mode + ')';
};