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

    // 5. blob: 图片转成 dataURL，否则外部下载器拿不到；单张超时 8 秒自动跳过，不阻塞整批
    var tasks = [];
    for (var q = 0; q < out.length; q++) {
      var it = out[q];
      if (/^blob:/i.test(it.u)) tasks.push(it);
      else if (/^data:image/i.test(it.u)) tasks.push(it);
    }
    var results = new Array(tasks.length);
    var pending = tasks.length;
    if (pending === 0) {
      report({ ref: location.href, title: document.title || "", imgs: out });
      return;
    }

    function done() {
      pending--;
      if (pending > 0) return;
      var finalList = [];
      // 先放普通条目，再放 blob/data 处理后的条目，保证全部都在且顺序稳定
      var isSpecial = {};
      for (var t = 0; t < tasks.length; t++) isSpecial[tasks[t].u] = 1;
      for (var b = 0; b < out.length; b++) {
        if (!isSpecial[out[b].u]) finalList.push(out[b]);
      }
      for (var c = 0; c < tasks.length; c++) {
        if (results[c]) finalList.push(results[c]);
      }
      report({ ref: location.href, title: document.title || "", imgs: finalList });
    }

    tasks.forEach(function (it, index) {
      if (/^data:image/i.test(it.u)) {
        results[index] = it;
        done();
        return;
      }
      var settled = false;
      function finish(v) {
        if (settled) return;
        settled = true;
        results[index] = v;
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
            if (d && d.indexOf("data:image") === 0) {
              it.u = d;
              finish(it);
            } else {
              finish(null);
            }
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