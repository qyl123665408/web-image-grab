package com.doubao.imagegrab;

import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 原图宽度识别与分组控制器（v1.6.0）。
 * - 每次抓取结果生成一轮会话；只有用户第一次打开「按宽度」时才启动后台识别；
 * - 已由缩略图确认为原图尺寸的图片直接计入已知，其余图片交给 ThumbnailLoader.probeSize 后台补齐
 *   （最多 2 个并发任务，未滚动到的图片也会处理）；
 * - 每次识别完成/失败都计入进度；失败或无法解码的图片归入「宽度未知」，可单独重试；
 * - 重新抓取时重置会话、取消旧任务并丢弃旧回调，旧页任务不会影响新页的分组、进度与勾选。
 */
public class WidthGroupController {

    public interface Listener {
        void onWidthGroupsChanged();
    }

    public static class Group {
        /** 原图宽度（px）；未知组为 0。 */
        public final int width;
        public final boolean unknown;
        /** 组内图片，顺序沿用传入的完整列表/当前网格顺序。 */
        public final List<ImageItem> items;

        Group(int width, boolean unknown, List<ImageItem> items) {
            this.width = width;
            this.unknown = unknown;
            this.items = items;
        }

        public String label() {
            return unknown ? "宽度未知" : width + " px";
        }
    }

    private static final int PENDING = 0;
    private static final int KNOWN = 1;
    private static final int UNKNOWN = 2;

    private final ThumbnailLoader loader;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Listener listener;

    private final List<ImageItem> sessionItems = new ArrayList<>();
    private final Map<String, ImageItem> itemByUrl = new HashMap<>();
    private final Map<String, Integer> statusByUrl = new HashMap<>();
    private int generation = 0;
    private boolean started = false;
    private int knownCount = 0;
    private int unknownCount = 0;

    public WidthGroupController(ThumbnailLoader loader) {
        this.loader = loader;
    }

    public void setListener(Listener l) {
        listener = l;
    }

    /** 新的一次抓取结果：清空上一轮状态并取消旧任务。 */
    public void reset(List<ImageItem> items) {
        generation++;
        if (loader != null) loader.cancelSizeProbes();
        sessionItems.clear();
        itemByUrl.clear();
        statusByUrl.clear();
        started = false;
        knownCount = 0;
        unknownCount = 0;
        if (items != null) {
            for (ImageItem it : items) {
                if (it == null) continue;
                sessionItems.add(it);
                if (it.url != null) itemByUrl.put(it.url, it);
            }
        }
        notifyListener();
    }

    public int total() {
        return sessionItems.size();
    }

    public int knownCount() {
        return knownCount;
    }

    public int unknownCount() {
        return unknownCount;
    }

    public int processedCount() {
        return knownCount + unknownCount;
    }

    public int pendingCount() {
        return Math.max(0, sessionItems.size() - processedCount());
    }

    public boolean isStarted() {
        return started;
    }

    public boolean isBusy() {
        return started && pendingCount() > 0;
    }

    /** 第一次打开「按宽度」时启动本轮识别；已启动则直接复用进度。 */
    public void ensureStarted() {
        if (started) return;
        started = true;
        for (ImageItem it : sessionItems) {
            if (it == null) continue;
            if (it.url != null && it.w > 0 && it.h > 0) {
                statusByUrl.put(it.url, KNOWN);
                knownCount++;
            } else if (it.url != null) {
                statusByUrl.put(it.url, PENDING);
            }
        }
        notifyListener();
        final int gen = generation;
        for (ImageItem it : sessionItems) {
            if (it == null || it.url == null) continue;
            if (statusOf(it.url) == PENDING) requestSize(it, gen);
        }
    }

    /** 缩略图预览读取到原图尺寸时回调（主线程）。识别中或重试中同样能提前完成该图片。 */
    public void onItemSizeConfirmed(ImageItem item) {
        if (!started || item == null || item.url == null || item.w <= 0 || item.h <= 0) return;
        if (itemByUrl.get(item.url) != item) return; // 旧抓取会话的对象，忽略
        int st = statusOf(item.url);
        if (st == KNOWN || st == PENDING && !isTracked(item.url)) return;
        if (st == KNOWN) return;
        if (st == PENDING || st == UNKNOWN) {
            if (st == UNKNOWN) unknownCount = Math.max(0, unknownCount - 1);
            statusByUrl.put(item.url, KNOWN);
            knownCount++;
            notifyListener();
        }
    }

    /** 只重试「宽度未知」的图片；原已选中的图片保持选中，不自动补选新归组图片。 */
    public void retryUnknown() {
        if (!started) return;
        List<ImageItem> targets = new ArrayList<>();
        for (ImageItem it : sessionItems) {
            if (it == null || it.url == null) continue;
            if (statusOf(it.url) == UNKNOWN) {
                statusByUrl.put(it.url, PENDING);
                unknownCount = Math.max(0, unknownCount - 1);
                targets.add(it);
            }
        }
        if (targets.isEmpty()) {
            notifyListener();
            return;
        }
        notifyListener();
        final int gen = generation;
        for (ImageItem it : targets) requestSize(it, gen);
    }

    /**
     * 按当前完整列表顺序生成分组：宽度从大到小，未知项置底；尚未识别的待处理图片暂不显示在分组中。
     * 选中状态不在本类保存，始终由 SelectionManager 中的同一批 ImageItem 读取。
     */
    public List<Group> groups(List<ImageItem> order) {
        Map<Integer, List<ImageItem>> byWidth = new TreeMap<Integer, List<ImageItem>>(Collections.<Integer>reverseOrder());
        List<ImageItem> unknown = new ArrayList<>();
        if (order != null) {
            for (ImageItem it : order) {
                if (it == null || it.url == null) continue;
                int st = statusOf(it.url);
                ImageItem sessionItem = itemByUrl.get(it.url);
                if (sessionItem == null || sessionItem != it) continue;
                if (st == KNOWN && it.w > 0) {
                    List<ImageItem> list = byWidth.get(it.w);
                    if (list == null) {
                        list = new ArrayList<>();
                        byWidth.put(it.w, list);
                    }
                    list.add(it);
                } else if (st == UNKNOWN) {
                    unknown.add(it);
                }
            }
        }
        List<Group> res = new ArrayList<>();
        for (Map.Entry<Integer, List<ImageItem>> e : byWidth.entrySet()) {
            res.add(new Group(e.getKey(), false, e.getValue()));
        }
        if (!unknown.isEmpty()) res.add(new Group(0, true, unknown));
        return res;
    }

    private boolean isTracked(String url) {
        return isStarted() && statusByUrl.containsKey(url);
    }

    private int statusOf(String url) {
        Integer st = statusByUrl.get(url);
        return st == null ? -1 : st;
    }

    private void requestSize(final ImageItem item, final int gen) {
        final String url = item.url;
        if (loader == null) {
            handleProbeResult(gen, url, 0, 0);
            return;
        }
        loader.probeSize(url, new ThumbnailLoader.SizeCallback() {
            @Override
            public void onSize(String u, int width, int height) {
                if (gen != generation) return; // 旧抓取会话的回调直接丢弃
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    handleProbeResult(gen, url, width, height);
                } else {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            handleProbeResult(gen, url, width, height);
                        }
                    });
                }
            }
        });
    }

    private void handleProbeResult(int gen, String url, int width, int height) {
        if (gen != generation) return;
        ImageItem item = itemByUrl.get(url);
        if (item == null) return;
        int st = statusOf(url);
        if (st != PENDING && st != UNKNOWN) return;
        if (width > 0 && height > 0) {
            item.setConfirmedSize(width, height);
            if (st == UNKNOWN) unknownCount = Math.max(0, unknownCount - 1);
            statusByUrl.put(url, KNOWN);
            knownCount++;
        } else if (item.w > 0 && item.h > 0) {
            // 探测失败前缩略图已确认了原图尺寸：保留已确认值，按成功计
            if (st == UNKNOWN) unknownCount = Math.max(0, unknownCount - 1);
            statusByUrl.put(url, KNOWN);
            knownCount++;
        } else if (st == PENDING) {
            statusByUrl.put(url, UNKNOWN);
            unknownCount++;
        }
        notifyListener();
    }

    private void notifyListener() {
        if (listener != null) listener.onWidthGroupsChanged();
    }
}