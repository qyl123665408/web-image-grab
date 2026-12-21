(function () {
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

    // 5. blob: 图片转成 dataURL，否则外部下载器拿不到；处理完统一回调原生层
    var finalList = [];
    var idx = 0;
    function finish() {
      AndroidBridge.onImages(JSON.stringify({
        ref: location.href,
        title: document.title || "",
        imgs: finalList
      }));
    }
    function next() {
      if (idx >= out.length) { finish(); return; }
      var it = out[idx++];
      if (/^blob:/i.test(it.u)) {
        fetch(it.u)
          .then(function (r) { return r.blob(); })
          .then(function (b) {
            return new Promise(function (res) {
              var fr = new FileReader();
              fr.onload = function () { res(fr.result); };
              fr.onerror = function () { res(null); };
              fr.readAsDataURL(b);
            });
          })
          .then(function (d) {
            if (d && d.indexOf("data:image") === 0) { it.u = d; finalList.push(it); }
            next();
          })
          .catch(function () { next(); });
      } else if (/^data:image/i.test(it.u)) {
        finalList.push(it);
        next();
      } else {
        finalList.push(it);
        next();
      }
    }
    next();
  } catch (err) {
    try {
      AndroidBridge.onImages(JSON.stringify({ ref: location.href, error: String(err), imgs: [] }));
    } catch (e) {}
  }
})();