package com.doubao.imagegrab;

/** 抓取到的一张图片（列表数据模型）。 */
public class ImageItem {
    public String url;
    public int w;
    public int h;
    public boolean selected;
    /** 当前抓取会话中是否已提交过下载（仅用于界面标记，不持久化）。 */
    public boolean downloaded;

    public ImageItem(String url, int w, int h) {
        this.url = url;
        this.w = w;
        this.h = h;
    }
}