package com.doubao.imagegrab;

/** 抓取到的一张图片（列表数据模型）。 */
public class ImageItem {
    /** 图片地址，同时作为一次抓取会话内的唯一标识。 */
    public String url;
    public int w;
    public int h;
    /** 网页原始顺序（0 开始）。 */
    public int origIndex;
    public boolean selected;
    /** 点选顺序：未选中为 0，选中为 1..N。 */
    public int selectOrder;
    /** 当前抓取会话中是否已提交过下载（仅用于界面标记，不持久化）。 */
    public boolean downloaded;

    public ImageItem(String url, int w, int h) {
        this(url, w, h, 0);
    }

    public ImageItem(String url, int w, int h, int origIndex) {
        this.url = url;
        this.w = w;
        this.h = h;
        this.origIndex = origIndex;
    }
}