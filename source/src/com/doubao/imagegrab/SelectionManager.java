package com.doubao.imagegrab;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 管理批量选择、自定义排序及撤销（v1.6.0）。
 * - 排序模式：网页顺序（按抓取时的原始顺序）、点选顺序（按用户点击选中的先后编号）、自定义顺序（拖动/快捷排序后）；
 * - 选中图片在任意模式下都会显示实时编号（1..N），取消选中自动补齐序号；
 * - 所有修改操作都会先压入撤销栈（最多 30 步）；
 * - 支持按区间、按序号表达式、按图片标识批量选择/取消，已选整体置顶/置底/移动，保持组内相对顺序；
 * - 首尾连选、按宽度组全选/取消均先计算真正变化的图片，整批只记一步撤销；没有变化不占撤销记录；
 * - 同一页面再次抓取时可序列化/恢复选择状态与自定义顺序。
 */
public class SelectionManager {

    public static final int MODE_WEB = 0;
    public static final int MODE_CLICK = 1;
    public static final int MODE_CUSTOM = 2;
    public static final String[] MODE_LABELS = {"网页顺序", "点选顺序", "自定义顺序"};

    private static final int MAX_UNDO = 30;
    private static final int MAX_PERSIST_ITEMS = 800;

    private static class Snapshot {
        List<ImageItem> order;
        Map<String, Integer> selectedOrder;
        int mode;
        int clickSeq;
    }

    private final List<ImageItem> order = new ArrayList<>();
    private final List<Snapshot> undo = new ArrayList<>();
    private int mode = MODE_WEB;
    private int clickSeq = 0;
    private boolean showSelectedOnly = false;

    /** 载入一次新的抓取结果，并尝试恢复同一页面上次的选择状态与顺序。 */
    public int load(List<ImageItem> scanned, String savedJson) {
        order.clear();
        undo.clear();
        mode = MODE_WEB;
        clickSeq = 0;
        showSelectedOnly = false;
        if (scanned != null) {
            for (int i = 0; i < scanned.size(); i++) {
                ImageItem it = scanned.get(i);
                it.origIndex = i;
                it.selected = false;
                it.selectOrder = 0;
                it.downloaded = false;
                order.add(it);
            }
        }
        sortByOrig();
        if (savedJson == null || savedJson.isEmpty() || order.isEmpty()) return 0;
        try {
            JSONObject o = new JSONObject(savedJson);
            int savedMode = o.optInt("mode", MODE_WEB);
            if (savedMode < MODE_WEB || savedMode > MODE_CUSTOM) savedMode = MODE_WEB;
            Map<String, ImageItem> byUrl = new HashMap<>();
            for (ImageItem it : order) {
                if (isPersistable(it.url)) byUrl.put(it.url, it);
            }
            // 恢复相对顺序：只调整可持久化（http/https）图片在它们原本占据的槽位里的先后，内嵌图片位置不动
            JSONArray ord = o.optJSONArray("ord");
            if (ord != null && savedMode != MODE_WEB) {
                List<ImageItem> saved = new ArrayList<>();
                Map<String, Boolean> seen = new HashMap<>();
                for (int i = 0; i < ord.length(); i++) {
                    String u = ord.optString(i, "");
                    ImageItem it = byUrl.get(u);
                    if (it != null && !seen.containsKey(u)) {
                        seen.put(u, Boolean.TRUE);
                        saved.add(it);
                    }
                }
                for (ImageItem it : order) {
                    if (byUrl.containsKey(it.url) && !seen.containsKey(it.url)) {
                        seen.put(it.url, Boolean.TRUE);
                        saved.add(it);
                    }
                }
                List<Integer> slots = new ArrayList<>();
                for (int i = 0; i < order.size(); i++) {
                    if (byUrl.containsKey(order.get(i).url)) slots.add(i);
                }
                List<ImageItem> reordered = new ArrayList<>(order);
                for (int k = 0; k < slots.size() && k < saved.size(); k++) {
                    reordered.set(slots.get(k), saved.get(k));
                }
                order.clear();
                order.addAll(reordered);
            }
            mode = savedMode;
            if (mode == MODE_WEB) sortByOrig();
            // 恢复选择状态与点选顺序（按保存时的点选先后）
            JSONArray sel = o.optJSONArray("sel");
            int restored = 0;
            if (sel != null) {
                for (int i = 0; i < sel.length(); i++) {
                    ImageItem it = byUrl.get(sel.optString(i, ""));
                    if (it != null && !it.selected) {
                        it.selected = true;
                        it.selectOrder = ++clickSeq;
                        restored++;
                    }
                }
            }
            return restored;
        } catch (Throwable t) {
            return 0;
        }
    }

    public String serialize() {
        try {
            JSONObject o = new JSONObject();
            o.put("mode", mode);
            JSONArray ord = new JSONArray();
            int c = 0;
            for (ImageItem it : order) {
                if (isPersistable(it.url) && c < MAX_PERSIST_ITEMS) {
                    ord.put(it.url);
                    c++;
                }
            }
            JSONArray sel = new JSONArray();
            List<ImageItem> selectedByClick = new ArrayList<>();
            for (ImageItem it : order) {
                if (it.selected && isPersistable(it.url)) selectedByClick.add(it);
            }
            Collections.sort(selectedByClick, new Comparator<ImageItem>() {
                @Override
                public int compare(ImageItem a, ImageItem b) {
                    return Integer.compare(a.selectOrder, b.selectOrder);
                }
            });
            int sc = 0;
            for (ImageItem it : selectedByClick) {
                if (sc >= MAX_PERSIST_ITEMS) break;
                sel.put(it.url);
                sc++;
            }
            o.put("ord", ord);
            o.put("sel", sel);
            String s = o.toString();
            return s.length() > 300000 ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    private static boolean isPersistable(String url) {
        return url != null && url.length() <= 2048 && (url.startsWith("http://") || url.startsWith("https://"));
    }

    private void sortByOrig() {
        Collections.sort(order, new Comparator<ImageItem>() {
            @Override
            public int compare(ImageItem a, ImageItem b) {
                return Integer.compare(a.origIndex, b.origIndex);
            }
        });
    }

    // ==================== 查询 ====================

    public int size() {
        return order.size();
    }

    public List<ImageItem> all() {
        return order;
    }

    public int getMode() {
        return mode;
    }

    public String modeLabel() {
        return MODE_LABELS[mode];
    }

    public boolean isShowSelectedOnly() {
        return showSelectedOnly;
    }

    public void setShowSelectedOnly(boolean v) {
        showSelectedOnly = v;
    }

    public int selectedCount() {
        int n = 0;
        for (ImageItem it : order) if (it.selected) n++;
        return n;
    }

    /** 最终保存顺序：点选模式下按点击先后，其余模式按当前列表顺序。 */
    public List<ImageItem> selectedInSaveOrder() {
        List<ImageItem> res = new ArrayList<>();
        if (mode == MODE_CLICK) {
            for (ImageItem it : order) if (it.selected) res.add(it);
            Collections.sort(res, new Comparator<ImageItem>() {
                @Override
                public int compare(ImageItem a, ImageItem b) {
                    return Integer.compare(a.selectOrder, b.selectOrder);
                }
            });
        } else {
            for (ImageItem it : order) if (it.selected) res.add(it);
        }
        return res;
    }

    /** 当前界面展示的列表：仅显示已选时返回已选图片（按最终顺序）。 */
    public List<ImageItem> viewList() {
        if (showSelectedOnly) return selectedInSaveOrder();
        return new ArrayList<>(order);
    }

    /** 图片的实时编号（1..N），未选中返回 0。 */
    public int numberOf(ImageItem target) {
        if (target == null || !target.selected) return 0;
        int n = 0;
        for (ImageItem it : selectedInSaveOrder()) {
            n++;
            if (it == target) return n;
        }
        return 0;
    }

    public boolean canUndo() {
        return !undo.isEmpty();
    }

    // ==================== 选择操作 ====================

    private void pushUndo() {
        Snapshot s = new Snapshot();
        s.order = new ArrayList<>(order);
        s.selectedOrder = new HashMap<>();
        for (ImageItem it : order) {
            if (it.selected) s.selectedOrder.put(it.url, it.selectOrder);
        }
        s.mode = mode;
        s.clickSeq = clickSeq;
        undo.add(s);
        if (undo.size() > MAX_UNDO) undo.remove(0);
    }

    private void normalizeClickOrder() {
        List<ImageItem> selected = new ArrayList<>();
        for (ImageItem it : order) {
            if (it.selected) selected.add(it);
            else it.selectOrder = 0;
        }
        Collections.sort(selected, new Comparator<ImageItem>() {
            @Override
            public int compare(ImageItem a, ImageItem b) {
                return Integer.compare(a.selectOrder, b.selectOrder);
            }
        });
        int n = 0;
        for (ImageItem it : selected) it.selectOrder = ++n;
        clickSeq = n;
    }

    private int maxSelectOrder() {
        int max = 0;
        for (ImageItem it : order) if (it.selected && it.selectOrder > max) max = it.selectOrder;
        return max;
    }

    private void selectOne(ImageItem it) {
        if (it.selected) return;
        it.selected = true;
        it.selectOrder = maxSelectOrder() + 1;
        clickSeq = it.selectOrder;
    }

    /** 切换单张图片的选中状态；取消选中后自动补齐序号。 */
    public boolean toggle(ImageItem it) {
        if (it == null) return false;
        pushUndo();
        boolean now = !it.selected;
        if (it.selected) {
            it.selected = false;
            it.selectOrder = 0;
            normalizeClickOrder();
        } else {
            selectOne(it);
        }
        return now;
    }

    public void selectAll() {
        if (selectedCount() == order.size()) return;
        pushUndo();
        for (ImageItem it : order) selectOne(it);
        clickSeq = maxSelectOrder();
    }

    public void selectNone() {
        if (selectedCount() == 0) return;
        pushUndo();
        clearSelection();
    }

    private void clearSelection() {
        for (ImageItem it : order) {
            it.selected = false;
            it.selectOrder = 0;
        }
        clickSeq = 0;
    }

    public void invert() {
        pushUndo();
        List<String> oldSelected = new ArrayList<>();
        for (ImageItem it : order) if (it.selected) oldSelected.add(it.url);
        clearSelection();
        for (ImageItem it : order) {
            if (!oldSelected.contains(it.url)) selectOne(it);
        }
        clickSeq = maxSelectOrder();
    }

    /**
     * 按当前完整列表的 1 起始位置批量选中（追加到已选）。返回新增数量。
     * 没有新增时不写撤销栈。
     */
    public int selectPositions(List<Integer> positions) {
        if (positions == null || positions.isEmpty()) return 0;
        List<Integer> sorted = new ArrayList<>(new HashSet<>(positions));
        Collections.sort(sorted);
        List<ImageItem> targets = new ArrayList<>();
        for (Integer p : sorted) {
            if (p == null || p < 1 || p > order.size()) continue;
            targets.add(order.get(p - 1));
        }
        return selectItems(targets);
    }

    /**
     * 按图片标识批量选中（只追加未选中的图片，顺序按传入列表的顺序；忽略重复项与不在当前列表的图片）。
     * 先找出真正变化的图片，再统一记录一次撤销；没有变化返回 0 且不占撤销记录。
     */
    public int selectItems(List<ImageItem> targets) {
        if (targets == null || targets.isEmpty()) return 0;
        Set<ImageItem> inOrder = Collections.newSetFromMap(new IdentityHashMap<ImageItem, Boolean>());
        inOrder.addAll(order);
        Set<ImageItem> seen = Collections.newSetFromMap(new IdentityHashMap<ImageItem, Boolean>());
        List<ImageItem> changed = new ArrayList<>();
        for (ImageItem it : targets) {
            if (it == null || !inOrder.contains(it) || it.selected || !seen.add(it)) continue;
            changed.add(it);
        }
        if (changed.isEmpty()) return 0;
        pushUndo();
        for (ImageItem it : changed) selectOne(it);
        clickSeq = maxSelectOrder();
        return changed.size();
    }

    /**
     * 按图片标识批量取消勾选。整批只记一步撤销；没有变化返回 0 且不占撤销记录。
     * 取消后按原来的点选先后顺序自动补齐剩余已选图片的编号。
     */
    public int deselectItems(List<ImageItem> targets) {
        if (targets == null || targets.isEmpty()) return 0;
        Set<ImageItem> inOrder = Collections.newSetFromMap(new IdentityHashMap<ImageItem, Boolean>());
        inOrder.addAll(order);
        Set<ImageItem> seen = Collections.newSetFromMap(new IdentityHashMap<ImageItem, Boolean>());
        List<ImageItem> changed = new ArrayList<>();
        for (ImageItem it : targets) {
            if (it == null || !inOrder.contains(it) || !it.selected || !seen.add(it)) continue;
            changed.add(it);
        }
        if (changed.isEmpty()) return 0;
        pushUndo();
        for (ImageItem it : changed) {
            it.selected = false;
            it.selectOrder = 0;
        }
        normalizeClickOrder();
        return changed.size();
    }

    /** 统计指定图片集合中已选中的数量。 */
    public int selectedCountOf(List<ImageItem> items) {
        if (items == null) return 0;
        int n = 0;
        for (ImageItem it : items) if (it != null && it.selected) n++;
        return n;
    }

    /**
     * 区间选择，例如第 10～50 张（按当前完整列表位置，含端点）。越界返回 -1。
     */
    public int selectRange(int from, int to) {
        return selectRange(order, from, to);
    }

    /**
     * 在指定的展示列表（完整网格或某个宽度组当前固定的列表）内按 1 起始位置取区间。
     * 端点顺序无关，新增图片始终按从前到后的顺序追加；越界返回 -1。
     */
    public int selectRange(List<ImageItem> sourceOrder, int from, int to) {
        if (sourceOrder == null || sourceOrder.isEmpty()) return -1;
        int a = Math.min(from, to), b = Math.max(from, to);
        if (a < 1 || b > sourceOrder.size()) return -1;
        List<ImageItem> targets = new ArrayList<>();
        for (int i = a; i <= b; i++) targets.add(sourceOrder.get(i - 1));
        return selectItems(targets);
    }

    /**
     * 指定序号选择，格式如 1-10,15,20-35（支持中文逗号/空格分隔）。
     * 成功返回新增数量，格式错误抛 IllegalArgumentException。
     */
    public int selectByExpression(String expr) throws IllegalArgumentException {
        if (expr == null || expr.trim().isEmpty()) throw new IllegalArgumentException("请输入序号，例如 1-10,15,20-35");
        String[] parts = expr.trim().split("[,，、;；\\s]+");
        List<Integer> pos = new ArrayList<>();
        int n = order.size();
        for (String raw : parts) {
            if (raw.isEmpty()) continue;
            String token = raw.trim();
            int dash = -1;
            for (int i = 1; i < token.length(); i++) {
                char ch = token.charAt(i);
                if (ch == '-' || ch == '~' || ch == '～') {
                    dash = i;
                    break;
                }
            }
            try {
                if (dash > 0) {
                    int a = Integer.parseInt(token.substring(0, dash).trim());
                    int b = Integer.parseInt(token.substring(dash + 1).trim());
                    if (a > b) {
                        int t = a;
                        a = b;
                        b = t;
                    }
                    if (a < 1 || b > n) throw new IllegalArgumentException("序号超出范围（共 " + n + " 张）：" + token);
                    for (int i = a; i <= b; i++) pos.add(i);
                } else {
                    int v = Integer.parseInt(token);
                    if (v < 1 || v > n) throw new IllegalArgumentException("序号超出范围（共 " + n + " 张）：" + token);
                    pos.add(v);
                }
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("无法识别的序号：" + token + "（示例：1-10,15,20-35）");
            }
        }
        if (pos.isEmpty()) throw new IllegalArgumentException("请输入序号，例如 1-10,15,20-35");
        return selectPositions(pos);
    }

    // ==================== 排序操作 ====================

    public void setMode(int newMode) {
        if (newMode < MODE_WEB || newMode > MODE_CUSTOM || newMode == mode) return;
        pushUndo();
        mode = newMode;
        if (mode == MODE_WEB) sortByOrig();
    }

    /** 整体倒序（作用于当前完整列表）。 */
    public void reverseAll() {
        if (order.size() < 2) return;
        pushUndo();
        Collections.reverse(order);
        mode = MODE_CUSTOM;
    }

    /** 已选图片组整体置顶，保持组内相对顺序。 */
    public void moveSelectedTop() {
        List<ImageItem> sel = selectedInSaveOrder();
        if (sel.isEmpty()) return;
        pushUndo();
        List<ImageItem> rest = new ArrayList<>();
        for (ImageItem it : order) if (!it.selected) rest.add(it);
        order.clear();
        order.addAll(sel);
        order.addAll(rest);
        mode = MODE_CUSTOM;
    }

    /** 已选图片组整体置底，保持组内相对顺序。 */
    public void moveSelectedBottom() {
        List<ImageItem> sel = selectedInSaveOrder();
        if (sel.isEmpty()) return;
        pushUndo();
        List<ImageItem> rest = new ArrayList<>();
        for (ImageItem it : order) if (!it.selected) rest.add(it);
        order.clear();
        order.addAll(rest);
        order.addAll(sel);
        mode = MODE_CUSTOM;
    }

    /** 把已选图片组整体移动到完整列表的第 pos1 位（1 起始），保持组内相对顺序。 */
    public boolean moveSelectedTo(int pos1) {
        List<ImageItem> sel = selectedInSaveOrder();
        if (sel.isEmpty() || pos1 < 1 || pos1 > order.size()) return false;
        pushUndo();
        List<ImageItem> rest = new ArrayList<>();
        for (ImageItem it : order) if (!it.selected) rest.add(it);
        int at = Math.min(pos1 - 1, rest.size());
        List<ImageItem> res = new ArrayList<>();
        res.addAll(rest.subList(0, at));
        res.addAll(sel);
        res.addAll(rest.subList(at, rest.size()));
        order.clear();
        order.addAll(res);
        mode = MODE_CUSTOM;
        return true;
    }

    /**
     * 在「已选排序」列表中把第 from 位拖到第 to 位（0 起始，都是已选图片的下标）。
     * 非选中图片保持原位，只替换已选槽位里的次序。
     */
    public boolean moveSelected(int from, int to) {
        List<ImageItem> sel = selectedInSaveOrder();
        if (from < 0 || to < 0 || from >= sel.size() || to >= sel.size() || from == to) return false;
        pushUndo();
        ImageItem moved = sel.remove(from);
        sel.add(to, moved);
        applySelectedRelative(sel);
        mode = MODE_CUSTOM;
        return true;
    }

    private void applySelectedRelative(List<ImageItem> newSelectedOrder) {
        List<Integer> slots = new ArrayList<>();
        for (int i = 0; i < order.size(); i++) {
            if (order.get(i).selected) slots.add(i);
        }
        for (int k = 0; k < slots.size() && k < newSelectedOrder.size(); k++) {
            order.set(slots.get(k), newSelectedOrder.get(k));
        }
    }

    /** 只把已选图片的相对顺序倒过来（已选排序面板里的“倒序”）。 */
    public boolean reverseSelected() {
        List<ImageItem> sel = selectedInSaveOrder();
        if (sel.size() < 2) return false;
        pushUndo();
        Collections.reverse(sel);
        applySelectedRelative(sel);
        mode = MODE_CUSTOM;
        return true;
    }

    /** 把已选列表里第 index 张移到最前（top=true）或最后（top=false）。 */
    public boolean moveSelectedItemToEdge(int index, boolean top) {
        List<ImageItem> sel = selectedInSaveOrder();
        if (index < 0 || index >= sel.size() || sel.size() < 2) return false;
        int target = top ? 0 : sel.size() - 1;
        if (target == index) return false;
        return moveSelected(index, target);
    }

    /** 恢复网页原始顺序（保留当前勾选与点选序号）。 */
    public void resetOriginal() {
        pushUndo();
        sortByOrig();
        mode = MODE_WEB;
    }

    public boolean undo() {
        if (undo.isEmpty()) return false;
        Snapshot s = undo.remove(undo.size() - 1);
        order.clear();
        order.addAll(s.order);
        for (ImageItem it : order) {
            it.selected = false;
            it.selectOrder = 0;
        }
        for (ImageItem it : order) {
            Integer so = s.selectedOrder.get(it.url);
            if (so != null) {
                it.selected = true;
                it.selectOrder = so;
            }
        }
        mode = s.mode;
        clickSeq = s.clickSeq;
        return true;
    }
}