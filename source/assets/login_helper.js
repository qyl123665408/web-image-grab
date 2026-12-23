/*
 * 网页抓图 v1.12.1 登录助手页面脚本（通用「我的」页文字识别适配器）
 * 设计原则：
 * - 只读取当前顶层页面的可见 DOM 文字与结构，不访问 iframe / shadow DOM / Cookie / localStorage
 * - 不包含任何站点密码或固定密钥；密码只在 fill_form 调用参数里短暂出现，绝不写入属性/存储/返回值/日志
 * - 所有查找都要求「可见、启用、文字精确匹配、候选唯一」；找不到或出现多个候选就返回失败，交给原生停止
 * - 表单字段优先匹配当前视口内、与密码框同一表单/字段组、紧邻密码框上方的输入框，
 *   避免页面同时渲染「账号登录 / 手机登录」两套表单时把隐藏/屏幕外的另一套误判为多个候选
 * - 账号切换支持常见网页路径：我的页退出登录 / 我的页切换账号 / 系统设置 → 更换账号或退出登录 /
 *   我的页 → 账号与安全 / 账号管理 → 退出登录；只点击安全白名单文字，绝不点注销账号、删除账号
 * - 每一步只返回非敏感结果对象，由原生按一次性随机键 window[key] 读取
 */
(function () {
    if (window.__wigLH && window.__wigLH.version >= 5) return 'ok';

    var S = {
        ME_TEXTS: ['我', '我的'],
        // 明确会退出当前登录态的文字；不含「退出」「注销账号」「删除账号」等危险/歧义词
        LOGOUT_TEXTS: ['退出登录', '退出登陆', '退出帐号', '退出账号', '退出当前账号', '退出当前帐号', '退出此账号', '退出此帐号', '安全退出', '注销登录'],
        // 直接切换/更换账号入口（可能直接打开登录页，也可能进入账号管理页）
        SWITCH_TEXTS: ['切换账号', '切换帐号', '更换账号', '更换帐号', '账号切换', '帐号切换', '登录其他账号', '登录其他帐号', '使用其他账号登录'],
        // 账号列表页的新增账号入口
        ADD_ACCOUNT_TEXTS: ['添加账号', '添加帐号', '新增账号', '新增帐号'],
        // 账号安全/账号管理父级入口，只在进入设置类页面后作为导航层级
        ACCOUNT_CENTER_TEXTS: ['账号与安全', '帐号与安全', '账户与安全', '帐户与安全', '账号安全', '帐号安全', '账号管理', '帐号管理', '账户管理', '账号设置', '帐号设置', '账户设置', '安全中心', '账号中心', '用户中心', '登录与安全', '登录管理'],
        // 设置父级入口
        SETTINGS_TEXTS: ['系统设置', '设置', '通用设置', '个人设置', '我的设置'],
        LOGIN_ENTRY_TEXTS: ['登录', '立即登录', '请登录', '点击登录', '去登录', '未登录', '登录/注册', '登录 / 注册', '登录｜注册', '登录 | 注册', '登录或注册', '登录/注册账号', '马上登录', '现在登录'],
        PASSWORD_TAB_TEXTS: ['密码登录', '密码登陆', '账号登录', '账号登陆', '帐号登录', '帐号登陆', '账号密码登录', '密码/账号登录', '密码 / 账号登录', '使用密码登录', '用密码登录', '用户名登录'],
        LOGIN_BUTTON_TEXTS: ['登录', '立即登录', '登 录', '登入', '登录账号', '登录帐号', '确认登录', '安全登录']
    };

    function norm(s) {
        return (s == null ? '' : String(s)).replace(/[\u200b-\u200d\u2060\ufeff]/g, '').replace(/\u00a0/g, ' ').replace(/\s+/g, ' ').trim();
    }

    function textOf(el) {
        if (!el) return '';
        if (el.tagName === 'INPUT') return norm(el.value || el.getAttribute('aria-label') || el.placeholder || '');
        return norm(el.textContent || '');
    }

    function isClippedOut(el) {
        try {
            var r = el.getBoundingClientRect();
            var p = el.parentElement, n = 0;
            while (p && p !== document.body && p !== document.documentElement && n < 30) {
                var cs = window.getComputedStyle(p);
                var ox = cs ? cs.overflowX : '', oy = cs ? cs.overflowY : '';
                var cx = /hidden|clip/.test(ox), cy = /hidden|clip/.test(oy);
                if (cx || cy) {
                    var pr = p.getBoundingClientRect();
                    if (cx && (r.right <= pr.left + 1 || r.left >= pr.right - 1)) return true;
                    if (cy && (r.bottom <= pr.top + 1 || r.top >= pr.bottom - 1)) return true;
                }
                p = p.parentElement;
                n++;
            }
        } catch (e) {
        }
        return false;
    }

    function isVisible(el) {
        if (!el || !el.isConnected || el.hidden) return false;
        if (el.getAttribute && el.getAttribute('aria-hidden') === 'true') return false;
        try {
            var cs = window.getComputedStyle(el);
            if (!cs || cs.display === 'none' || cs.visibility === 'hidden' || cs.visibility === 'collapse') return false;
            if (parseFloat(cs.opacity || '1') <= 0.01) return false;
            // 检查祖先透明度（最多 30 层）
            var p = el.parentElement, n = 0;
            while (p && n < 30) {
                var pcs = window.getComputedStyle(p);
                if (pcs.display === 'none' || pcs.visibility === 'hidden' || pcs.visibility === 'collapse') return false;
                if (parseFloat(pcs.opacity || '1') <= 0.01) return false;
                p = p.parentElement; n++;
            }
            var r = el.getBoundingClientRect();
            if (r.width < 2 || r.height < 2) return false;
            if (isClippedOut(el)) return false;
            return true;
        } catch (e) {
            return false;
        }
    }

    function isEnabled(el) {
        if (!el) return false;
        if (el.disabled) return false;
        if (el.getAttribute && (el.getAttribute('aria-disabled') === 'true' || el.hasAttribute('inert'))) return false;
        try {
            var cs = window.getComputedStyle(el);
            if (cs && cs.pointerEvents === 'none') return false;
        } catch (e) {
        }
        return true;
    }

    function isUsable(el) {
        return isVisible(el) && isEnabled(el);
    }

    function inViewport(el) {
        try {
            var r = el.getBoundingClientRect();
            var v = viewportInfo();
            return r.bottom > 0 && r.top < v.vh && r.right > 0 && r.left < v.vw;
        } catch (e) {
            return false;
        }
    }

    function inHorizontalViewport(el) {
        try {
            var r = el.getBoundingClientRect();
            var v = viewportInfo();
            return r.right > 0 && r.left < v.vw;
        } catch (e) {
            return false;
        }
    }

    function dedupeDeepest(nodes) {
        var out = [];
        for (var i = 0; i < nodes.length; i++) {
            var el = nodes[i], skip = false;
            for (var j = 0; j < nodes.length; j++) {
                if (i !== j && el !== nodes[j] && el.contains(nodes[j])) {
                    skip = true; break;
                }
            }
            if (!skip) out.push(el);
        }
        return out;
    }

    function dedupeExact(nodes) {
        var out = [];
        for (var i = 0; i < nodes.length; i++) {
            if (out.indexOf(nodes[i]) < 0) out.push(nodes[i]);
        }
        return out;
    }

    // 遍历所有文本节点（不依赖标签名），兼容 uni-app / 小程序 H5 的 <uni-view>、<uni-text>、<uni-button>、
// Vant / WeUI 自定义组件等非标准标签；只返回直接包含指定文字的元素
    function textParents(root, test) {
        var out = [];
        var r = root || document.body || document.documentElement;
        if (!r || !document.createTreeWalker) return out;
        try {
            var w = document.createTreeWalker(r, NodeFilter.SHOW_TEXT, null, false);
            var n;
            while ((n = w.nextNode())) {
                var p = n.parentElement;
                if (!p) continue;
                var tag = p.tagName;
                if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'NOSCRIPT' || tag === 'TEXTAREA' || tag === 'OPTION') continue;
                var t = norm(n.nodeValue);
                if (!t) continue;
                if (test(t)) out.push(p);
            }
        } catch (e) {
        }
        return out;
    }

    function exactTextParents(root, texts) {
        var map = {};
        for (var i = 0; i < texts.length; i++) map[texts[i]] = true;
        return textParents(root, function (t) { return !!map[t]; });
    }

    function btnishClass(el) {
        var cls = (el.className && typeof el.className === 'string' ? el.className : '').toLowerCase();
        var id = (el.id || '').toLowerCase();
        var toks = (cls + ' ' + id).split(/\s+/);
        for (var i = 0; i < toks.length; i++) {
            var t = toks[i];
            if (!t) continue;
            // 排除 button-group / btn-wrap 这类“包裹容器”，避免把外层容器当按钮点
            if (/(group|wrap|wrapper|container|list|box|bar|row|panel)/.test(t)) continue;
            if (/^(btn|button|submit)$/.test(t)) return true;
            if (/(^|[-_])(btn|button|submit)$/.test(t)) return true;
            if (/^(btn|button|submit)[-_]/.test(t)) return true;
            if (/(btn|button)btn$/.test(t)) return true;
        }
        return false;
    }

    // 把文字节点提升到真正可点击的按钮容器：<uni-button> / <van-button> / <taro-button-core> / .btn 等
    function clickableTarget(el) {
        if (!el) return el;
        var cur = el, d = 0;
        while (cur && d < 3) {
            var tag = (cur.tagName || '').toLowerCase();
            if (tag === 'button' || tag === 'a' || tag === 'input') return cur;
            if (cur.getAttribute && (cur.getAttribute('role') || '').toLowerCase() === 'button') return cur;
            if (!/(group|wrap|wrapper|container|list|box|bar|row|panel)/.test(tag) &&
                (/-button($|-)|^button($|-)|btn($|-)/.test(tag))) return cur;
            if (btnishClass(cur)) return cur;
            cur = cur.parentElement; d++;
        }
        return el;
    }

    function findExact(texts, selector) {
        var out = [];
        // 1) 直接文本节点：覆盖所有标准与自定义标签（uni-text / uni-view / van-cell 等）
        var byText = exactTextParents(document.body || document.documentElement, texts);
        for (var a = 0; a < byText.length; a++) out.push(byText[a]);
        // 2) 原生 input 按钮
        var ins = document.querySelectorAll('input[type="button"],input[type="submit"]');
        for (var b = 0; b < ins.length; b++) {
            if (texts.indexOf(textOf(ins[b])) >= 0) out.push(ins[b]);
        }
        // 3) 兜底：文字被拆分到多个子节点（如 <button><span>登</span><span>录</span></button>）或非文本内容
        var sel = selector || 'a,button,[role="button"],[role="tab"],[role="link"],li,div,span,p,label,[class*="btn" i],[class*="button" i]';
        var all = document.querySelectorAll(sel);
        for (var i = 0; i < all.length; i++) {
            var el = all[i];
            var t = textOf(el);
            if (texts.indexOf(t) < 0) continue;
            out.push(el);
        }
        var filtered = [];
        for (var k = 0; k < out.length; k++) {
            var e = clickableTarget(out[k]);
            if (!e || filtered.indexOf(e) >= 0) continue;
            if (!isUsable(e)) continue;
            filtered.push(e);
        }
        return dedupeDeepest(filtered);
    }

    function viewportInfo() {
        var vh = window.innerHeight || document.documentElement.clientHeight || 0;
        var vw = window.innerWidth || document.documentElement.clientWidth || 0;
        var se = document.scrollingElement || document.documentElement;
        var docH = Math.max(se.scrollHeight || 0, document.body ? document.body.scrollHeight : 0, vh);
        return { vh: vh, vw: vw, docH: docH, sy: window.pageYOffset || 0 };
    }

    function inTopDocumentArea(el) {
        var r = el.getBoundingClientRect();
        var v = viewportInfo();
        var docTop = r.top + v.sy;
        var limit = Math.max(240, Math.min(v.vh * 0.6, 640));
        if (docTop >= -6 && docTop <= limit) return true;
        // 固定顶栏在页面滚动后仍位于视口顶部
        var vLimit = Math.min(v.vh * 0.45, 360);
        return r.top >= -6 && r.top <= vLimit;
    }

    // 判断一个节点是否是真正的弹层：role/aria-modal 直接算；仅 class/id 命中时还必须是 fixed/absolute 定位
    // 或不占满整屏的浮层，避免把 class 里带 dialog/alert/sheet 字样的整页容器误当成弹层，导致页面上的
    // 「退出登录」「系统设置」被整体过滤掉
    function isOverlayNode(node) {
        if (!node || node.nodeType !== 1) return false;
        var role = (node.getAttribute('role') || '').toLowerCase();
        if (role === 'dialog' || role === 'alertdialog' || node.getAttribute('aria-modal') === 'true') return true;
        var cls = ((node.className && typeof node.className === 'string' ? node.className : '') + ' ' + (node.id || '')).toLowerCase();
        if (!/modal|dialog|popup|sheet|confirm|alert|overlay/.test(cls)) return false;
        try {
            var cs = window.getComputedStyle(node);
            if (cs && (cs.position === 'fixed' || cs.position === 'absolute')) return true;
            var r = node.getBoundingClientRect();
            var v = viewportInfo();
            if (r.width > 0 && r.height > 0 && r.height < v.vh * 0.92) return true;
        } catch (e) {
        }
        return false;
    }

    function overlayAncestor(el) {
        var p = el ? el.parentElement : null, n = 0;
        while (p && p !== document.body && p !== document.documentElement && n < 30) {
            if (isOverlayNode(p)) return p;
            p = p.parentElement;
            n++;
        }
        return null;
    }

    function findLogout() {
        var raw = findExact(S.LOGOUT_TEXTS);
        var list = [];
        for (var i = 0; i < raw.length; i++) {
            // 退出确认弹层里的“退出登录”按钮不算个人中心页的已登录标记
            var el = raw[i];
            if (!inHorizontalViewport(el)) continue;
            if (overlayAncestor(el)) continue;
            list.push(el);
        }
        // 只保留可见且可用的（findExact 已筛选）
        if (list.length === 0) return { status: 'none', el: null };
        if (list.length === 1) return { status: 'one', el: list[0] };
        return { status: 'ambiguous', el: null };
    }

    function findNavByTexts(texts) {
        var raw = findExact(texts);
        var list = [];
        for (var i = 0; i < raw.length; i++) {
            var el = raw[i];
            if (overlayAncestor(el)) continue;
            if (!inHorizontalViewport(el)) continue;
            list.push(el);
        }
        if (list.length === 0) return { status: 'none', el: null };
        if (list.length === 1) return { status: 'one', el: list[0] };
        var v = viewportInfo();
        var scored = [];
        for (var j = 0; j < list.length; j++) {
            var e = list[j], r = e.getBoundingClientRect();
            var score = 0;
            if (inViewport(e)) score += 30;
            if (r.top > v.vh * 0.08 && r.top < v.vh * 0.94) score += 10;
            if (e.closest('li,a,button,[role="button"],[role="menuitem"],[class*="item" i],[class*="cell" i],[class*="row" i],[class*="menu" i]')) score += 20;
            if (e.closest('header,nav,footer,[class~="top"],[class*="header" i],[class*="topbar" i],[class*="top-bar" i],[class*="tabbar" i],[class*="bottom" i]')) score -= 35;
            var cls = ((e.className && typeof e.className === 'string' ? e.className : '') + ' ' + (e.id || '')).toLowerCase();
            if (/setting|account|logout|switch|menu|item|cell/.test(cls)) score += 15;
            scored.push({ el: e, score: score });
        }
        scored.sort(function (a, b) { return b.score - a.score; });
        if (scored[0].score >= 20 && scored[0].score - scored[1].score >= 20) {
            return { status: 'one', el: scored[0].el };
        }
        return { status: 'ambiguous', el: null };
    }

    function findLoginEntry() {
        var list = findExact(S.LOGIN_ENTRY_TEXTS);
        var v = viewportInfo();
        var top = [];
        for (var i = 0; i < list.length; i++) {
            if (!inHorizontalViewport(list[i])) continue;
            if (inTopDocumentArea(list[i])) top.push(list[i]);
        }
        // 顶部没有登录入口时，允许使用当前屏幕内、非底栏的登录入口（部分站点把「立即登录」放在头像卡片中部）
        if (top.length === 0) {
            for (var k = 0; k < list.length; k++) {
                var e = list[k];
                if (!inViewport(e)) continue;
                var er = e.getBoundingClientRect();
                if (er.top >= v.vh * 0.72) continue;
                if (e.closest('footer,nav,[role="navigation"],[class*="bottom" i],[class*="tabbar" i]')) continue;
                top.push(e);
            }
        }
        if (top.length === 0) return { status: 'none', el: null };
        if (top.length === 1) return { status: 'one', el: top[0] };
        // 多个顶部登录入口时按位置/常见容器择优，分差不够就判定不唯一
        var scored = [];
        for (var j = 0; j < top.length; j++) {
            var el = top[j], r = el.getBoundingClientRect();
            var docTop = r.top + viewportInfo().sy;
            var score = Math.max(0, 30 - docTop / 20);
            var cls = ((el.className || '') + ' ' + (el.id || '')).toString().toLowerCase();
            var topChrome = el.closest('header,nav,[role="navigation"],[class*="header" i],[class*="topbar" i],[class*="top-bar" i],[class*="navbar" i]');
            if (topChrome) score += 100;
            var p = el.closest('[class*="top" i],[class*="user" i],[class*="avatar" i],[class*="login" i],[class*="profile" i]');
            if (p) score += 40;
            // 页面最顶部（通常是顶栏）的「登录」入口优先于页面内卡片里的「立即登录」
            if (docTop < 70) score += 80;
            if (/login|user|avatar|header|top|profile/.test(cls)) score += 15;
            // 底栏里的登录入口优先级低
            if (r.top >= viewportInfo().vh * 0.55) score -= 40;
            scored.push({ el: el, score: score });
        }
        scored.sort(function (a, b) { return b.score - a.score; });
        if (scored.length >= 2 && scored[0].score - scored[1].score < 20) {
            return { status: 'ambiguous', el: null };
        }
        return { status: 'one', el: scored[0].el };
    }

    function meScore(el) {
        var r = el.getBoundingClientRect();
        var v = viewportInfo();
        var score = 0;
        if (r.bottom <= v.vh + 6 && r.top >= v.vh * 0.5) {
            score += 100 + Math.round((r.top / Math.max(1, v.vh)) * 20);
        } else {
            var docBottom = r.bottom + v.sy;
            if (docBottom >= v.docH - 160) score += 60;
        }
        var ctx = el.closest('nav,footer,[role="navigation"],[class*="tab" i],[class*="bottom" i],[id*="tab" i],[id*="Tab" i]');
        if (ctx) score += 50;
        var cls = ((el.className || '') + ' ' + (el.id || '')).toString().toLowerCase();
        if (/tab|bottom|nav|footer|me|mine|user/.test(cls)) score += 10;
        // 顶层 header 里的“我的”不是底部导航入口
        if (el.closest('header,[class*="header" i],[class*="topbar" i]') && r.top < v.vh * 0.35) score -= 60;
        return score;
    }

    function findMe() {
        var all = findExact(S.ME_TEXTS);
        var list = [];
        for (var k = 0; k < all.length; k++) {
            if (inHorizontalViewport(all[k])) list.push(all[k]);
        }
        if (list.length === 0) return { status: 'none', el: null };
        if (list.length === 1) return { status: 'one', el: list[0] };
        var scored = [];
        for (var i = 0; i < list.length; i++) scored.push({ el: list[i], score: meScore(list[i]) });
        scored.sort(function (a, b) { return b.score - a.score; });
        if (scored[0].score >= 80 && scored[0].score - scored[1].score >= 25) {
            return { status: 'one', el: scored[0].el };
        }
        return { status: 'ambiguous', el: null };
    }

    function visiblePasswordInputs() {
        var all = document.querySelectorAll('input[type="password"],input[type="PASSWORD"]');
        var usable = [];
        var inVp = [];
        for (var i = 0; i < all.length; i++) {
            var el = all[i];
            if (el.disabled || el.readOnly) continue;
            if (!isUsable(el)) continue;
            var r = el.getBoundingClientRect();
            if (r.width < 30 || r.height < 12) continue;
            usable.push(el);
            if (inViewport(el)) inVp.push(el);
        }
        // 页面同时渲染两套登录表单时，优先使用当前屏幕内正在显示的那一套
        return inVp.length > 0 ? inVp : usable;
    }

    function fieldLabel(el) {
        var parts = [];
        if (el.placeholder) parts.push(el.placeholder);
        if (el.getAttribute('aria-placeholder')) parts.push(el.getAttribute('aria-placeholder'));
        if (el.getAttribute('aria-label')) parts.push(el.getAttribute('aria-label'));
        if (el.name) parts.push(el.name);
        if (el.id) parts.push(el.id);
        if (el.autocomplete) parts.push(el.autocomplete);
        try {
            if (el.id) {
                var labels = document.querySelectorAll('label[for="' + (window.CSS && CSS.escape ? CSS.escape(el.id) : el.id) + '"]');
                for (var i = 0; i < labels.length; i++) parts.push(labels[i].textContent || '');
            }
        } catch (e) {
        }
        var closestLabel = el.closest('label');
        if (closestLabel && (closestLabel.textContent || '').length <= 40) {
            parts.push(closestLabel.textContent || '');
        }
        // 自定义占位文字：部分 H5 页面把「请输入账号/手机号」画在旁边的 span/div 里，
        // 而不是写在 input 的 placeholder 属性上。读取只包含当前这一个输入框的最近 2 层容器文字。
        try {
            var p = el.parentElement;
            for (var depth = 0; p && depth < 3; depth++) {
                var ins = p.querySelectorAll('input');
                if (ins.length === 1) {
                    var ptxt = norm(p.textContent || '');
                    if (ptxt && ptxt.length <= 60) parts.push(ptxt);
                }
                p = p.parentElement;
            }
        } catch (e) {
        }
        var sib = el.previousElementSibling;
        for (var s = 0; sib && s < 2; s++) {
            var st = norm(sib.textContent || '');
            if (st && st.length <= 40) parts.push(st);
            sib = sib.previousElementSibling;
        }
        var next = el.nextElementSibling;
        if (next) {
            var nt = norm(next.textContent || '');
            if (nt && nt.length <= 40) parts.push(nt);
        }
        return parts.join(' ');
    }

    function sameFieldGroup(el, pwd) {
        if (!el || !pwd) return false;
        if (el.form && pwd.form && el.form === pwd.form) return true;
        var p = el.parentElement;
        for (var i = 0; p && i < 4; i++) {
            if (p.contains(pwd)) {
                // 容器里同时包含其它密码框则说明不是同一组字段
                var pwds = p.querySelectorAll('input[type="password"]');
                return pwds.length <= 1;
            }
            p = p.parentElement;
        }
        return false;
    }

    function isSearchLike(el) {
        var s = ((el.placeholder || '') + ' ' + (el.name || '') + ' ' + (el.id || '') + ' ' + (el.className || '') + ' ' + (el.getAttribute('type') || '')).toLowerCase();
        if (/搜索|search|find|query|keyword/.test(s) && !/账号|帐号|用户|邮箱|手机|account|user|email|phone|mobile|login/.test(s)) return true;
        var form = el.closest('form');
        if (form && /search/i.test((form.className || '') + ' ' + (form.id || '') + ' ' + (form.action || ''))) {
            if (!/account|user|login|密码|登录/.test((form.textContent || '').slice(0, 200))) return true;
        }
        return false;
    }

    function verticalDistance(a, b) {
        var ra = a.getBoundingClientRect(), rb = b.getBoundingClientRect();
        return Math.abs((ra.top + ra.bottom) / 2 - (rb.top + rb.bottom) / 2);
    }

    function findAccountInput(pwd) {
        var all = document.querySelectorAll('input');
        var scored = [];
        var rp = pwd.getBoundingClientRect();
        var pcx = (rp.left + rp.right) / 2;
        var v = viewportInfo();
        for (var i = 0; i < all.length; i++) {
            var el = all[i];
            var type = (el.getAttribute('type') || 'text').toLowerCase();
            if (['password', 'hidden', 'checkbox', 'radio', 'submit', 'button', 'file', 'image', 'reset'].indexOf(type) >= 0) continue;
            if (el.disabled || el.readOnly) continue;
            if (!isUsable(el)) continue;
            var r = el.getBoundingClientRect();
            if (r.width < 60 || r.height < 16) continue;
            if (isSearchLike(el)) continue;
            var meta = (fieldLabel(el) + ' ' + (el.className || '') + ' ' + (el.getAttribute('data-placeholder') || '')).toLowerCase();
            var score = 0;
            var labelHit = /账号|帐号|用户名|手机号|手机|邮箱|account|username|user|email|phone|mobile|tel|login/.test(meta);
            if (labelHit) score += 65;
            if (/验证码|邀请码|推荐码|优惠码|captcha|smscode|verifycode|verify_code|otp|one-time|mfa|动态码/.test(meta)) score -= 150;
            // 屏幕外 / 被隐藏的第二套表单（如账号登录与手机登录同时存在）降权
            var vp = inViewport(el);
            if (vp) score += 45;
            else if (r.bottom <= 0 || r.top >= v.vh || r.right <= 0 || r.left >= v.vw) score -= 70;
            var sameForm = el.form && pwd.form && el.form === pwd.form;
            if (sameForm) score += 25;
            else if (sameFieldGroup(el, pwd)) score += 20;
            // 纵向关系：账号框通常在密码框正上方，距离越近越可信；在密码框下方则明显不寻常
            var gap = rp.top - r.bottom; // >0 表示在密码框上方
            if (gap >= -24 && gap <= 160) score += 30;
            else if (gap > 160 && gap <= 320) score += 15;
            else if (gap < -24) score -= 25;
            // 与密码框水平对齐（同一列）更可能是同一表单
            var cx = (r.left + r.right) / 2;
            if (Math.abs(cx - pcx) <= 48) score += 15;
            var d = verticalDistance(el, pwd);
            scored.push({ el: el, score: score, dist: d, gap: Math.abs(gap), vp: vp, labelHit: labelHit });
        }
        if (scored.length === 0) return { status: 'none', el: null };
        scored.sort(function (a, b) { return (b.score - a.score) || (a.dist - b.dist); });
        if (scored[0].score < 40) return { status: 'none', el: null };
        if (scored.length >= 2) {
            var first = scored[0], second = scored[1];
            var scoreDiff = first.score - second.score;
            if (scoreDiff < 10) {
                // 分数接近时：明显更贴近密码框（正上方、同一列）的优先
                if (first.vp === second.vp && first.gap + 20 < second.gap) return { status: 'one', el: first.el };
                if (first.vp !== second.vp) return { status: 'one', el: first.el };
                return { status: 'ambiguous', el: null };
            }
        }
        return { status: 'one', el: scored[0].el };
    }

    function isTopmostAtCenter(el) {
        try {
            var r = el.getBoundingClientRect();
            var v = viewportInfo();
            var x = (r.left + r.right) / 2, y = (r.top + r.bottom) / 2;
            if (x < 1 || y < 1 || x > v.vw - 1 || y > v.vh - 1) return false;
            var hit = document.elementFromPoint(x, y);
            if (!hit) return true;
            return hit === el || el.contains(hit) || hit.contains(el);
        } catch (e) {
            return true;
        }
    }

    function findLoginButton(pwd, account) {
        var raw = [];
        // 1) 文本节点直接命中登录文案：兼容 uni-app / Vant / 小程序 H5 等自定义标签按钮，
        //    不依赖 button/div/span 标签名；命中后提升到 <uni-button> / .btn 等真正可点的容器
        var byText = textParents(document.body || document.documentElement, function (t) {
            return S.LOGIN_BUTTON_TEXTS.indexOf(t) >= 0;
        });
        for (var a = 0; a < byText.length; a++) raw.push(clickableTarget(byText[a]));
        // 2) 原生 input 按钮
        var ins = document.querySelectorAll('input[type="submit"],input[type="button"]');
        for (var b = 0; b < ins.length; b++) raw.push(ins[b]);
        // 3) 兜底：文字被拆分到多个子节点，或按钮容器由子元素拼出文案
        var sel = 'button,a,[role="button"],[role="tab"],[class*="btn" i],[class*="button" i],[class*="submit" i],div,span';
        var all = document.querySelectorAll(sel);
        for (var i = 0; i < all.length; i++) {
            var t = textOf(all[i]);
            if (S.LOGIN_BUTTON_TEXTS.indexOf(t) < 0) continue;
            raw.push(clickableTarget(all[i]));
        }
        // 按元素本身去重：不再用“保留最内层”，否则会把 <uni-button> 丢掉只剩内部 <uni-text>
        var cand = [];
        for (var c = 0; c < raw.length; c++) {
            if (raw[c] && cand.indexOf(raw[c]) < 0) cand.push(raw[c]);
        }
        var valid = [];
        var pwdTop = pwd.getBoundingClientRect().top;
        for (var j = 0; j < cand.length; j++) {
            var el = cand[j];
            var tag = el.tagName;
            var txt = (tag === 'INPUT') ? norm(el.value || '') : textOf(el);
            var isSubmit = tag === 'INPUT' && (el.getAttribute('type') || '').toLowerCase() === 'submit';
            if (S.LOGIN_BUTTON_TEXTS.indexOf(txt) < 0 && !(isSubmit && /登录|登陆|login/i.test(txt))) continue;
            // 排除“密码登录/账号登录”切换标签
            if (/密码登录|账号登录|帐号登录|验证码登录|短信登录/.test(txt)) continue;
            if (!isUsable(el)) continue;
            var r = el.getBoundingClientRect();
            if (r.width < 24 || r.height < 16) continue;
            if (!inHorizontalViewport(el)) continue;
            valid.push({ el: el, r: r });
        }
        // 登录页顶部往往还有一个「登录」入口/标题。真正的提交按钮一定在密码框下方或同一水平区域，
        // 先把完全位于密码框上方的候选剔掉，避免在表单按钮需要滚动才露出时误点顶部入口导致页面刷新
        var below = [];
        for (var vb = 0; vb < valid.length; vb++) {
            if (valid[vb].r.bottom > pwdTop + 10) below.push(valid[vb]);
        }
        if (below.length > 0) valid = below;
        var usable = [], inVp = [], relaxed = [], relaxedVp = [];
        for (var v = 0; v < valid.length; v++) {
            var ve = valid[v].el;
            relaxed.push(ve);
            if (inViewport(ve)) relaxedVp.push(ve);
            // 中心点被其他层完全遮挡的按钮不是当前可见的提交按钮（如叠在下面的另一套登录表单）
            if (!isTopmostAtCenter(ve)) continue;
            usable.push(ve);
            if (inViewport(ve)) inVp.push(ve);
        }
        // 自定义组件（uni-button 等）有时中心点命中内部文字节点、透明遮罩或 pointer-events 布局与原生按钮不同；
        // 严格过滤后一个候选都不剩时，回退到“可见 + 尺寸 + 文案命中”的候选，避免真实按钮被全部误杀
        if (usable.length === 0 && relaxed.length > 0) {
            usable = relaxed;
            inVp = relaxedVp;
        }
        usable = dedupeExact(usable);
        inVp = dedupeExact(inVp);
        // 登录表单在当前屏幕内，优先使用视口内的登录按钮；这样另一套未显示的登录方式
        // （被 overflow 裁剪 / 纵向排在屏幕外）里的「登录」按钮不会造成多候选误判
        var nodes = inVp.length > 0 ? inVp : usable;
        if (nodes.length === 0) return { status: 'none', el: null, count: 0 };
        var scored = [];
        for (var k = 0; k < nodes.length; k++) {
            var bt = nodes[k];
            var tagN = (bt.tagName || '').toUpperCase();
            var lowTag = tagN.toLowerCase();
            var score = 0;
            var type = (bt.getAttribute('type') || '').toLowerCase();
            var customBtn = tagN !== 'BUTTON' && tagN !== 'INPUT' && (/(^|[-_])(button|btn)($|[-_])/.test(lowTag) || /^button[-_]|^btn[-_]|btn$/.test(lowTag) || btnishClass(bt));
            if (tagN === 'BUTTON') score += 55;
            if (tagN === 'INPUT' && type === 'submit') score += 60;
            if (tagN === 'INPUT' && type === 'button') score += 40;
            // 自定义按钮标签：uni-button / van-button / taro-button-core 等
            if (customBtn) score += 55;
            if (bt.getAttribute('role') === 'button') score += 30;
            var form = pwd.form || pwd.closest('form');
            if (form && bt.closest('form') === form) score += 30;
            var rb = bt.getBoundingClientRect(), rp = pwd.getBoundingClientRect();
            var d = verticalDistance(bt, pwd);
            if (d <= 320) score += 15;
            if (rb.top >= rp.top - 10) score += 20; // 登录按钮通常与密码框同区且在下方
            else score -= 50; // 密码框上方/页头的「登录」入口不是表单提交按钮
            if (rb.top >= rp.bottom - 20) score += 20;
            if (Math.abs((rb.left + rb.right) / 2 - (rp.left + rp.right) / 2) <= 48) score += 15;
            if (account && rb.top >= account.getBoundingClientRect().bottom - 10) score += 5;
            if (inViewport(bt)) score += 25; else if (rb.bottom <= 0 || rb.top >= viewportInfo().vh) score -= 35;
            // 非按钮标签（div/span/自定义 view）按普通容器规则评分：过宽的大容器不是按钮，带 btn 类名加分
            if (tagN !== 'BUTTON' && tagN !== 'INPUT' && !customBtn) {
                if (rb.height > 120) score -= 80;
                var cls = ((bt.className && typeof bt.className === 'string' ? bt.className : '') + ' ' + (bt.id || '')).toString().toLowerCase();
                if (/btn|button|submit|login-btn|loginbtn/.test(cls)) score += 20;
                if (/tab|switch|link|title/.test(cls)) score -= 20;
            }
            if (bt.closest('header,nav,footer')) score -= 25;
            scored.push({ el: bt, score: score });
        }
        scored.sort(function (a, b) { return b.score - a.score; });
        if (scored[0].score < 30) return { status: 'none', el: null, count: scored.length };
        if (scored.length >= 2 && scored[0].score - scored[1].score < 8) {
            return { status: 'ambiguous', el: null, count: scored.length };
        }
        return { status: 'one', el: scored[0].el, count: scored.length };
    }

    function findPasswordTab() {
        var list = findExact(S.PASSWORD_TAB_TEXTS);
        if (list.length === 0) {
            // 兼容「使用密码登录 / 用密码登录 / 用户名登录」等短标签，只接受短文本且唯一；
            // 用文本节点遍历，兼容 uni-app / 自定义组件标签
            var picked = [];
            var tabRe = /^(使用|用)?密码(登录|登陆)$|^(账号|帐号|账号密码)登录$|^(账号|帐号)?密码登陆$|^用户名登录$/;
            var parents = textParents(document.body || document.documentElement, function (t) {
                return t.length <= 12 && tabRe.test(t);
            });
            for (var k = 0; k < parents.length; k++) {
                var el = parents[k];
                if (!isUsable(el)) continue;
                if (!inHorizontalViewport(el)) continue;
                picked.push(el);
            }
            // 兜底：文字被拆成多个子节点的标签
            var all = document.querySelectorAll('a,button,[role="tab"],[role="button"],li,span,div,p,[class*="tab" i]');
            for (var m = 0; m < all.length; m++) {
                var e2 = all[m], t2 = textOf(e2);
                if (!t2 || t2.length > 12) continue;
                if (!tabRe.test(t2)) continue;
                if (!isUsable(e2)) continue;
                if (!inHorizontalViewport(e2)) continue;
                picked.push(e2);
            }
            list = dedupeDeepest(picked);
        }
        if (list.length === 0) return { status: 'none', el: null };
        if (list.length === 1) return { status: 'one', el: list[0] };
        // 优先使用「密码登录 / 密码登陆 / 使用密码登录」
        for (var i = 0; i < list.length; i++) {
            var tx = textOf(list[i]);
            if (tx === '密码登录' || tx === '密码登陆' || tx === '使用密码登录' || tx === '用密码登录') return { status: 'one', el: list[i] };
        }
        return { status: 'ambiguous', el: null };
    }

    function detectChallenge(pwd) {
        // 1) 验证码输入框
        var inputs = document.querySelectorAll('input');
        for (var i = 0; i < inputs.length; i++) {
            var el = inputs[i];
            var type = (el.getAttribute('type') || 'text').toLowerCase();
            if (type === 'password' || type === 'hidden' || type === 'checkbox' || type === 'radio' || type === 'submit' || type === 'button') continue;
            if (!isUsable(el)) continue;
            if (!inViewport(el)) continue;
            var meta = fieldLabel(el);
            if (/验证码|captcha|smscode|verifycode|verify_code|otp|one-time|mfa|动态码/.test(meta)) return 'verify_input';
        }
        // 2) 滑块 / 图形验证组件
        var widgets = [];
        try {
            widgets = document.querySelectorAll('img[src*="captcha" i],[class*="captcha" i],[id*="captcha" i],[class*="slider-verify" i],[class*="slide-verify" i],[class*="geetest" i],iframe[src*="captcha" i]');
        } catch (e) {
        }
        for (var j = 0; j < widgets.length; j++) {
            if (isVisible(widgets[j]) && inViewport(widgets[j])) {
                var r = widgets[j].getBoundingClientRect();
                if (r.width >= 40 && r.height >= 24) return 'captcha_widget';
            }
        }
        // 3) 未勾选的协议/隐私同意框：只看复选框自己的标签文字，避免把“记住我”误判为协议
        var checks = document.querySelectorAll('input[type="checkbox"]');
        for (var k = 0; k < checks.length; k++) {
            var cb = checks[k];
            if (cb.checked || cb.disabled) continue;
            if (!isVisible(cb)) continue;
            var own = '';
            var lab = cb.closest('label');
            if (lab && (lab.textContent || '').length <= 100) own += ' ' + (lab.textContent || '');
            if (cb.id) {
                try {
                    var fl = document.querySelector('label[for="' + (window.CSS && CSS.escape ? CSS.escape(cb.id) : cb.id) + '"]');
                    if (fl && (fl.textContent || '').length <= 100) own += ' ' + (fl.textContent || '');
                } catch (e) {
                }
            }
            if (!own && cb.parentElement && (cb.parentElement.textContent || '').length <= 80) {
                own = cb.parentElement.textContent || '';
            }
            if (/同意|协议|已阅读|隐私政策|隐私条款/.test(own)) return 'agreement_unchecked';
        }
        // 4) 明确的验证提示文字（排除“验证码登录/短信登录”切换标签）
        var tags = document.querySelectorAll('div,span,p,label,button,h1,h2,h3,h4');
        for (var m = 0; m < tags.length; m++) {
            var t = norm(tags[m].textContent || '');
            if (!t || t.length > 40) continue;
            if (/^(短信)?验证码登录$|^短信登录$|^密码登录$|^账号登录$/.test(t)) continue;
            if (/请完成安全验证|拖动滑块|滑块验证|完成验证码|图形验证码|二次验证|两步验证|请进行人机验证|请验证身份/.test(t)) {
                if (isVisible(tags[m])) return 'challenge_text';
            }
        }
        return '';
    }

    function detectLoginError() {
        var sels = ['[role="alert"]','[class*="error" i]','[class*="err" i]','[class*="toast" i]','[class*="message" i]','[class*="warn" i]','[class*="tip" i]'];
        var seen = [];
        for (var s = 0; s < sels.length; s++) {
            var list;
            try { list = document.querySelectorAll(sels[s]); } catch (e) { list = []; }
            for (var i = 0; i < list.length; i++) {
                var el = list[i];
                if (seen.indexOf(el) >= 0) continue;
                seen.push(el);
                var t = norm(el.textContent || '');
                if (!t || t.length > 90) continue;
                if (!isVisible(el)) continue;
                if (/账号或密码错误|账号密码错误|用户名或密码错误|用户名或密码|密码错误|密码不正确|账号不存在|账号不存在或密码|登录失败|手机号或密码|您的密码|invalid password|incorrect password|wrong password|login failed/i.test(t)) {
                    return true;
                }
            }
        }
        return false;
    }

    function findLogoutConfirm() {
        // 只在弹层/确认框内找确认按钮，不误点页面里原来的“退出登录”按钮
        var all = document.querySelectorAll('*');
        var roots = [];
        for (var i = 0; i < all.length; i++) {
            var el = all[i];
            if (el === document.body || el === document.documentElement) continue;
            var tagName = el.tagName;
            if (tagName === 'BUTTON' || tagName === 'A' || tagName === 'INPUT' || tagName === 'SPAN') continue;
            var role = (el.getAttribute('role') || '').toLowerCase();
            var cls = ((el.className && typeof el.className === 'string' ? el.className : '') + ' ' + (el.id || '')).toLowerCase();
            var isDialog = role === 'dialog' || role === 'alertdialog' || el.getAttribute('aria-modal') === 'true' || /modal|dialog|popup|sheet|confirm|alert|overlay/.test(cls);
            if (!isDialog) continue;
            if (!isVisible(el)) continue;
            if (!isOverlayNode(el)) continue;
            var txt = norm(el.textContent || '');
            if (!txt || txt.length < 4 || txt.length > 260) continue;
            if (!/退出|退出登录|确认退出|切换账号|切换帐号|更换账号|更换帐号|确认切换/.test(txt)) continue;
            var r = el.getBoundingClientRect();
            if (r.width < 160 || r.height < 80) continue;
            roots.push(el);
        }
        // 去掉嵌套的弹层节点，只保留最内层实际弹窗
        roots = dedupeDeepest(roots);
        if (roots.length === 0) return { status: 'none', el: null };
        var candidates = [];
        var preferred = ['退出登录', '退出登陆', '确认退出', '确认切换', '确定切换', '确定', '确认', '退出', '切换'];
        for (var a = 0; a < roots.length; a++) {
            var root = roots[a];
            var els = root.querySelectorAll('*');
            for (var b = 0; b < els.length; b++) {
                var e = els[b];
                var t = textOf(e);
                if (preferred.indexOf(t) < 0) continue;
                if (!isUsable(e)) continue;
                var rr = e.getBoundingClientRect();
                if (rr.width < 20 || rr.height < 14) continue;
                // 太宽的容器不是按钮
                if ((e.tagName === 'DIV' || e.tagName === 'SPAN') && rr.width > window.innerWidth * 0.96) continue;
                candidates.push(e);
            }
        }
        candidates = dedupeDeepest(candidates);
        if (candidates.length === 0) return { status: 'none', el: null };
        // 优先明确退出确认，其次确定/确认
        for (var p = 0; p < preferred.length; p++) {
            var matched = [];
            for (var c = 0; c < candidates.length; c++) {
                if (textOf(candidates[c]) === preferred[p]) matched.push(candidates[c]);
            }
            if (matched.length === 1) return { status: 'one', el: matched[0] };
            if (matched.length > 1) return { status: 'ambiguous', el: null };
        }
        return { status: 'none', el: null };
    }

    function clickEl(el) {
        try { el.scrollIntoView({ block: 'center', inline: 'nearest' }); } catch (e) { }
        try { el.click(); return true; } catch (e) { return false; }
    }

    function scrollAll(toBottom) {
        try {
            var se = document.scrollingElement || document.documentElement;
            var top = toBottom ? Math.max(se.scrollHeight || 0, document.body ? document.body.scrollHeight : 0) : 0;
            window.scrollTo(0, top);
            var nodes = document.querySelectorAll('div,main,section,ul,article');
            for (var i = 0; i < nodes.length; i++) {
                var el = nodes[i];
                try {
                    var cs = window.getComputedStyle(el);
                    if ((cs.overflowY === 'auto' || cs.overflowY === 'scroll') && el.scrollHeight > el.clientHeight + 60 && el.clientHeight > 120) {
                        el.scrollTop = toBottom ? el.scrollHeight : 0;
                    }
                } catch (e) {
                }
            }
            return true;
        } catch (e) {
            return false;
        }
    }

    function setNativeValue(el, value) {
        try { el.focus(); } catch (e) {
        }
        var proto = (el.tagName === 'TEXTAREA') ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
        var desc = Object.getOwnPropertyDescriptor(proto, 'value');
        if (desc && desc.set) desc.set.call(el, value); else el.value = value;
        try {
            el.dispatchEvent(new Event('input', { bubbles: true }));
            el.dispatchEvent(new Event('change', { bubbles: true }));
        } catch (e) {
            var ev = document.createEvent('HTMLEvents');
            ev.initEvent('input', true, false); el.dispatchEvent(ev);
            ev = document.createEvent('HTMLEvents');
            ev.initEvent('change', true, false); el.dispatchEvent(ev);
        }
        try { el.blur(); } catch (e) {
        }
    }

    function baseInfo() {
        var pwd = visiblePasswordInputs();
        var logout = findLogout();
        var login = findLoginEntry();
        var me = findMe();
        return {
            url: location.href,
            pwdCount: pwd.length,
            hasLogout: logout.status === 'one',
            logoutAmbiguous: logout.status === 'ambiguous',
            loginEntry: login.status === 'one',
            loginAmbiguous: login.status === 'ambiguous',
            hasMe: me.status === 'one',
            meAmbiguous: me.status === 'ambiguous'
        };
    }

    function exec(action, args) {
        args = args || {};
        var info;
        switch (action) {
            case 'inspect':
                info = baseInfo();
                info.challenge = detectChallenge(null);
                info.loginError = detectLoginError();
                info.pwdCount = visiblePasswordInputs().length;
                info.done = true;
                return info;
            case 'probe_profile':
                info = baseInfo();
                var confProbe = findLogoutConfirm();
                info.hasLogoutConfirm = confProbe.status === 'one';
                info.logoutConfirmAmbiguous = confProbe.status === 'ambiguous';
                info.challenge = detectChallenge(null);
                info.loginError = detectLoginError();
                info.pwdCount = visiblePasswordInputs().length;
                info.done = true;
                return info;
            case 'scroll_top':
                return { done: true, ok: scrollAll(false) };
            case 'scroll_bottom':
                return { done: true, ok: scrollAll(true) };
            case 'click_me': {
                var me = findMe();
                if (me.status !== 'one') return { done: true, clicked: false, reason: me.status };
                return { done: true, clicked: clickEl(me.el) };
            }
            case 'click_login_entry': {
                var login = findLoginEntry();
                if (login.status !== 'one') return { done: true, clicked: false, reason: login.status };
                return { done: true, clicked: clickEl(login.el) };
            }
            case 'click_password_tab': {
                var tab = findPasswordTab();
                if (tab.status !== 'one') return { done: true, clicked: false, reason: tab.status };
                return { done: true, clicked: clickEl(tab.el) };
            }
            case 'click_logout': {
                var logout = findLogout();
                if (logout.status !== 'one') return { done: true, clicked: false, reason: logout.status };
                return { done: true, clicked: clickEl(logout.el) };
            }
            case 'click_account_action': {
                var skip = (args && args.skipKinds && args.skipKinds.length) ? args.skipKinds : [];
                var kinds = ['logout', 'switch', 'add_account', 'account_center', 'settings'];
                var lastStatus = 'none';
                for (var ki = 0; ki < kinds.length; ki++) {
                    var kind = kinds[ki];
                    if (skip.indexOf(kind) >= 0) continue;
                    var found;
                    if (kind === 'logout') found = findLogout();
                    else if (kind === 'switch') found = findNavByTexts(S.SWITCH_TEXTS);
                    else if (kind === 'add_account') found = findNavByTexts(S.ADD_ACCOUNT_TEXTS);
                    else if (kind === 'account_center') found = findNavByTexts(S.ACCOUNT_CENTER_TEXTS);
                    else found = findNavByTexts(S.SETTINGS_TEXTS);
                    if (found.status === 'ambiguous') return { done: true, clicked: false, kind: kind, reason: 'ambiguous' };
                    if (found.status === 'one') return { done: true, clicked: clickEl(found.el), kind: kind };
                    lastStatus = found.status;
                }
                return { done: true, clicked: false, reason: lastStatus };
            }
            case 'click_logout_confirm': {
                var conf = findLogoutConfirm();
                if (conf.status !== 'one') return { done: true, clicked: false, reason: conf.status };
                return { done: true, clicked: clickEl(conf.el) };
            }
            case 'fill_form': {
                var pwds = visiblePasswordInputs();
                if (pwds.length !== 1) return { done: true, filled: false, reason: 'pwd_count_' + pwds.length };
                var p = pwds[0];
                var accRes = findAccountInput(p);
                if (accRes.status !== 'one') return { done: true, filled: false, reason: 'account_' + accRes.status };
                var btnRes = findLoginButton(p, accRes.el);
                if (btnRes.status !== 'one') return { done: true, filled: false, reason: 'button_' + btnRes.status + '_' + (btnRes.count || 0) };
                if (typeof args.account !== 'string' || typeof args.password !== 'string' || !args.account || !args.password) {
                    return { done: true, filled: false, reason: 'missing_args' };
                }
                setNativeValue(accRes.el, args.account);
                var accOk = accRes.el.value === args.account;
                if (!accOk) return { done: true, filled: false, reason: 'account_not_written' };
                setNativeValue(p, args.password);
                var pwdOk = p.value.length === args.password.length && p.value === args.password;
                if (!pwdOk) return { done: true, filled: false, reason: 'password_not_written' };
                return { done: true, filled: true, accountOk: true };
            }
            case 'click_login_button': {
                var pwds2 = visiblePasswordInputs();
                if (pwds2.length !== 1) return { done: true, clicked: false, reason: 'pwd_count_' + pwds2.length };
                var p2 = pwds2[0];
                var accRes2 = findAccountInput(p2);
                if (accRes2.status !== 'one') return { done: true, clicked: false, reason: 'account_' + accRes2.status };
                var btnRes2 = findLoginButton(p2, accRes2.el);
                if (btnRes2.status !== 'one') return { done: true, clicked: false, reason: 'button_' + btnRes2.status + '_' + (btnRes2.count || 0) };
                return { done: true, clicked: clickEl(btnRes2.el) };
            }
            case 'check_result': {
                info = baseInfo();
                info.challenge = detectChallenge(null);
                info.loginError = detectLoginError();
                info.done = true;
                return info;
            }
            default:
                return { done: true, error: 'unknown_action' };
        }
    }

    window.__wigLH = {
        version: 6,
        exec: function (action, args, key) {
            var out;
            try {
                out = exec(action, args);
            } catch (e) {
                out = { done: true, error: 'script_error' };
            }
            try { window[key] = out; } catch (e2) {
                window[key] = { done: true, error: 'report_failed' };
            }
        }
    };
    return 'ok';
})();