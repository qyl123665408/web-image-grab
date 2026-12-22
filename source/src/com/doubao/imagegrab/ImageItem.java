package com.doubao.imagegrab;

/** 抓取到的一张图片（列表数据模型）。 */
public class ImageItem {
    /** 图片地址，同时作为一次抓取会话内的唯一标识。 */
    public String url;
    /**
     * 网页提供的尺寸提示（例如 naturalWidth/naturalHeight、脚本里已声明的宽高）。
     * 只用于界面参考，不能作为按宽度分组的依据。
     */
    public int hintW;
    public int hintH;
    /**
     * 已确认的原图文件像素尺寸（v1.6.0）。
     * 0 表示尚未确认或识别失败；确认来源包括缩略图解码前读取的原始边界、后台尺寸探测。
     */
    public int w;
    public int h;
    /** 网页原始顺序（0 开始）。 */
    public int origIndex;
    public boolean selected;
    /** 点选顺序：未选中为 0，选中为 1..N。 */
    public int selectOrder;
    /** 当前抓取会话中是否已提交过下载（仅用于界面标记，不持久化）。 */
    public boolean downloaded;

    public ImageItem(String url, int hintW, int hintH) {
        this(url, hintW, hintH, 0);
    }

    public ImageItem(String url, int hintW, int hintH, int origIndex) {
        this.url = url;
        this.hintW = hintW > 0 ? hintW : 0;
        this.hintH = hintH > 0 ? hintH : 0;
        this.origIndex = origIndex;
    }

    /** 界面显示用宽度：优先已确认的原图宽度，没有时退回网页提示。 */
    public int displayWidth() {
        if (w > 0) return w;
        return hintW > 0 ? hintW : 0;
    }

    /** 界面显示用高度：优先已确认的原图高度，没有时退回网页提示。 */
    public int displayHeight() {
        if (h > 0) return h;
        return hintH > 0 ? hintH : 0;
    }

    /** 保存已确认的原图尺寸；width/height 无效时保留旧值，绝不用空尺寸覆盖已确认值。 */
    public boolean setConfirmedSize(int width, int height) {
        if (width <= 0 || height <= 0) return false;
        if (w == width && h == height) return false;
        w = width;
        h = height;
        return true;
    }
}