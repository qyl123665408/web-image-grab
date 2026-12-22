(function () {
  // 不再通过常驻的 JS 原生接口回传结果，避免向任意网页暴露原生对象。
  // 原生层先设置 window.__WIG_KEY = "本次扫描的随机键"，再注入本脚本；
  // 脚本把 JSON 字符串写到 window[键] 里，由原生层主动轮询读取。
  var KEY = window.__WIG_KEY;
  if (!KEY) return;

  function report(payload) {
    try { window[KEY] = JSON.stringify(payload); } catch (e) {}
  }

  try {
    var seen = {};
    var out = [];

    function abs(u) {
      if (!u) return null;
      u = String(u).trim().replace(/^["']|["']$/g, "");
      if (!u || /^(javascript:|about:|#)/i.test(u)) return null;
      try { return new URL(u, location.href).href; } catch (e) { return null; }
    }

    function add(u, w, h) {
      u = abs(u);
      if (!u || seen[u]) return;
      if (!/^(https?:|data:image\/|blob:)/i.test(u)) return;
      seen[u] = 1;
      out.push({ u: u, w: Math.round(w || 0), h: Math.round(h || 0) });
    }

    // 1. <img> 标签：当前地址 + srcset + 常见懒加载属性
    var imgs = document.images || [];
    for (var i = 0; i < imgs.length; i++) {
      var im = imgs[i];
      add(im.currentSrc || im.src, im.naturalWidth, im.naturalHeight);
      var ss = im.getAttribute("srcset");
      if (ss) {
        ss.split(",").forEach(function (p) { add(p.trim().split(/\s+/)[0], 0, 0); });
      }
      ["data-src", "data-original", "data-lazy-src", "data-lazy", "data-url", "data-echo", "data-img"].forEach(function (a) {
        var v = im.getAttribute(a);
        if (v) add(v, 0, 0);
      });
    }

    // 2. <picture><source>
    document.querySelectorAll("picture source").forEach(function (s) {
      var ss2 = s.getAttribute("srcset");
      if (ss2) ss2.split(",").forEach(function (p) { add(p.trim().split(/\s+/)[0], 0, 0); });
    });

    // 3. CSS 背景图（限制元素数量，避免超大页面卡顿）
    try {
      var all = document.querySelectorAll("*");
      var lim = Math.min(all.length, 4000);
      for (var k = 0; k < lim; k++) {
        var bg = getComputedStyle(all[k]).backgroundImage;
        if (bg && bg !== "none" && bg.indexOf("url(") >= 0) {
          var m = bg.match(/url\(([^)]+)\)/g) || [];
          for (var j = 0; j < m.length; j++) {
            add(m[j].replace(/^url\(/, "").replace(/\)$/, "").replace(/^["']|["']$/g, ""), 0, 0);
          }
        }
      }
    } catch (e) {}

    // 4. 网络层已加载的图片资源（懒加载、JS 插入、已滚走的也能捞到）
    try {
      performance.getEntriesByType("resource").forEach(function (e) {
        if (/\.(jpe?g|png|webp|gif|bmp|avif|svg)(\?|#|$)/i.test(e.name)) add(e.name, 0, 0);
      });
    } catch (e) {}

    // 5. blob: 图片转成 dataURL，否则外部下载器拿不到；单张超时 8 秒自动跳过，不阻塞整批。
    //    原地替换 out 数组对应位置的元素，异步完成先后不会改变网页原始顺序；
    //    data: 图片直接留在原位，不再被挪到列表末尾。
    var tasks = [];
    for (var q = 0; q < out.length; q++) {
      if (/^blob:/i.test(out[q].u)) tasks.push({ index: q, item: out[q] });
    }
    if (tasks.length === 0) {
      report({ ref: location.href, title: document.title || "", imgs: out });
      return;
    }
    var pending = tasks.length;

    function done() {
      pending--;
      if (pending > 0) return;
      var finalList = [];
      for (var b = 0; b < out.length; b++) {
        if (out[b] && out[b].u) finalList.push(out[b]);
      }
      report({ ref: location.href, title: document.title || "", imgs: finalList });
    }

    tasks.forEach(function (task) {
      var it = task.item;
      var settled = false;
      function finish(dataUrl) {
        if (settled) return;
        settled = true;
        if (dataUrl && dataUrl.indexOf("data:image") === 0) {
          it.u = dataUrl;
        } else {
          // 读取失败或超时：移除该占位，避免把无法下载的 blob 地址留给原生层
          out[task.index] = null;
        }
        done();
      }
      var timer = setTimeout(function () { finish(null); }, 8000);
      try {
        fetch(it.u)
          .then(function (r) { return r.blob(); })
          .then(function (b) {
            return new Promise(function (res, rej) {
              var fr = new FileReader();
              fr.onload = function () { res(fr.result); };
              fr.onerror = function () { rej(new Error("read error")); };
              fr.readAsDataURL(b);
            });
          })
          .then(function (d) {
            clearTimeout(timer);
            finish(d);
          })
          .catch(function () { clearTimeout(timer); finish(null); });
      } catch (e) {
        clearTimeout(timer);
        finish(null);
      }
    });
  } catch (err) {
    report({ ref: location.href, title: document.title || "", error: String(err), imgs: [] });
  }
})();