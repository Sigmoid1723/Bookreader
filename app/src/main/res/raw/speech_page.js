// Installed per EPUB document. Cache text offsets, never page coordinates: typesetting can change at any time.
function createBookreaderSpeech(window, document) {
    let cached;
    let spoken;

    function indexText(block) {
        const walker = document.createTreeWalker(block, NodeFilter.SHOW_TEXT);
        const nodes = [];
        let raw = "";
        while (walker.nextNode()) {
            const node = walker.currentNode;
            if (!node.length || node.parentElement.closest("script,style,[data-group]")) continue;
            nodes.push({node, start: raw.length});
            raw += node.data;
        }
        // Match Readium's HTML iterator, including its treatment of soft hyphens and nonbreaking spaces.
        const chars = [], offsets = [];
        for (let i = 0; i < raw.length; i++) {
            if (raw[i] === "\u00ad" || raw[i] === "\u200b") continue;
            const c = /[ \t\r\n\f]/.test(raw[i]) ? " " : raw[i];
            if (c === " " && (!chars.length || chars[chars.length - 1] === " ")) continue;
            offsets.push(i);
            chars.push(c);
        }
        return {nodes, offsets, text: chars.join("")};
    }

    function caretAt(x, y) {
        if (document.caretRangeFromPoint) return document.caretRangeFromPoint(x, y);
        const caret = document.caretPositionFromPoint?.(x, y);
        return caret && {startContainer: caret.offsetNode, startOffset: caret.offset};
    }

    function hit(x, y) {
        const caret = caretAt(x, y);
        if (!caret || caret.startContainer.nodeType !== Node.TEXT_NODE) return null;
        const node = caret.startContainer;
        const ink = document.createRange();
        ink.selectNodeContents(node);
        if (!Array.from(ink.getClientRects()).some(r => x >= r.left && x <= r.right && y >= r.top && y <= r.bottom)) return null;
        let block = node.parentElement;
        while (block.parentElement && block !== document.body &&
            window.getComputedStyle(block).display.startsWith("inline")) block = block.parentElement;
        const index = indexText(block);
        const entry = index.nodes.find(n => n.node === node);
        if (!entry) return null;
        // A caret is between characters. Prefer the character actually under the finger.
        let char = Math.min(caret.startOffset, node.length - 1);
        if (caret.startOffset > 0) {
            ink.setStart(node, caret.startOffset - 1);
            ink.setEnd(node, caret.startOffset);
            if (Array.from(ink.getClientRects()).some(r => x >= r.left && x <= r.right && y >= r.top && y <= r.bottom)) char = caret.startOffset - 1;
        }
        const raw = entry.start + char;
        const next = index.offsets.findIndex(offset => offset > raw);
        const lang = node.parentElement.closest("[lang], [xml\\:lang]");
        return {selector: selectorFor(block), text: index.text,
            offset: (next < 0 ? index.offsets.length : next) - 1,
            language: lang && (lang.lang || lang.getAttribute("xml:lang"))};
    }

    function selectorFor(block) {
        const path = [];
        for (let el = block; el && el !== document.documentElement; el = el.parentElement) {
            path.unshift(el.localName + ":nth-child(" + (Array.from(el.parentNode.children).indexOf(el) + 1) + ")");
        }
        return path.join(" > ") || ":root";
    }

    function visibleAnchor(top, bottom) {
        if (!document.body) return null;
        const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
        const range = document.createRange();
        while (walker.nextNode()) {
            const node = walker.currentNode;
            if (!node.data.trim() || node.parentElement.closest("script,style")) continue;
            range.selectNodeContents(node);
            const bounds = range.getBoundingClientRect();
            if (bounds.bottom <= top || bounds.top >= bottom) continue;
            for (const rect of range.getClientRects()) {
                const y = (Math.max(top, rect.top) + Math.min(bottom, rect.bottom)) / 2;
                if (rect.bottom <= top || rect.top >= bottom || rect.width <= 0) continue;
                const rtl = window.getComputedStyle(node.parentElement).direction === "rtl";
                const inset = Math.min(1, rect.width / 2);
                const match = hit(rtl ? rect.right - inset : rect.left + inset, y);
                if (!match) continue;
                const start = Math.max(0, match.offset);
                const highlight = match.text.slice(start).match(/^\s*\S{1,12}/u)?.[0];
                if (!highlight) continue;
                const end = start + highlight.length;
                return {selector: match.selector, highlight,
                    before: match.text.slice(Math.max(0, start - 32), start),
                    after: match.text.slice(end, end + 32)};
            }
        }
        return null;
    }

    // A visible paragraph can start several screens earlier. Locate text on its first visible line.
    function anchor(selector) {
        const {innerWidth, innerHeight} = window;
        const block = document.querySelector(selector);
        if (!block) return null;
        const walker = document.createTreeWalker(block, NodeFilter.SHOW_TEXT);
        const range = document.createRange();
        let start = 0;
        while (walker.nextNode()) {
            const node = walker.currentNode;
            range.selectNodeContents(node);
            for (const rect of range.getClientRects()) {
                const left = Math.max(0, rect.left);
                const top = Math.max(0, rect.top);
                const right = Math.min(innerWidth, rect.right);
                const bottom = Math.min(innerHeight, rect.bottom);
                if (right <= left || bottom <= top) continue;
                const rtl = window.getComputedStyle(node.parentElement).direction === "rtl";
                const inset = Math.min(1, (right - left) / 2);
                const caret = caretAt(rtl ? right - inset : left + inset, (top + bottom) / 2);
                if (caret?.startContainer !== node) continue;
                const text = block.textContent;
                const offset = start + caret.startOffset;
                if (!text.slice(0, offset).trim()) return null;
                const word = text.slice(offset).match(/^\s*\S{1,12}/u)?.[0];
                if (!word) continue;
                const end = offset + word.length;
                return {before: text.slice(Math.max(0, offset - 32), offset),
                    highlight: word, after: text.slice(end, end + 32)};
            }
            start += node.length;
        }
        return null;
    }

    function sentenceRange(selector, quote, before, word) {
        let block;
        try {
            block = selector ? document.querySelector(selector) : document.body || document.documentElement;
        } catch (_) {
            return null;
        }
        if (!block || !quote) return null;
        if (!cached || cached.block !== block || cached.quote !== quote || cached.before !== before) {
            const index = cached && cached.block === block && cached.index.nodes[0]?.node.isConnected
                ? cached.index : indexText(block);
            let start = before ? index.text.indexOf(before + quote) : -1;
            start = start < 0 ? index.text.indexOf(quote) : start + before.length;
            if (start < 0) return null;
            cached = {block, quote, before, index, start};
        }
        const {nodes, offsets} = cached.index;
        const start = word == null ? cached.start : cached.start + Math.min(Math.max(word, 0), quote.length - 1);
        const rawStart = offsets[start], rawEnd = offsets[word == null ? start + quote.length - 1 : start];
        const first = nodes.find(n => rawStart >= n.start && rawStart < n.start + n.node.length);
        const last = nodes.find(n => rawEnd >= n.start && rawEnd < n.start + n.node.length);
        if (!first || !last) return null;
        const range = document.createRange();
        range.setStart(first.node, rawStart - first.start);
        range.setEnd(last.node, rawEnd - last.start + 1);
        return range;
    }

    function sentenceRects(selector, quote, before) {
        return Array.from(sentenceRange(selector, quote, before)?.getClientRects() || []);
    }

    function follow(selector, quote, before, word, session, visible, align, scrolling, rtl) {
        const range = sentenceRange(selector, quote, before, word);
        if (!range) return false;
        const rect = range.getBoundingClientRect();
        if (!rect.width || !rect.height) return false;
        const {innerWidth: width, innerHeight: height, scrollX, scrollY} = window;
        const scroller = document.scrollingElement;
        const x = rect.left + rect.width / 2;
        const y = rect.top + rect.height / 2;
        const page = scrolling ? Math.floor((scrollY + y) / height) : Math.floor((scrollX + x) / width);
        // The viewport can move independently of speech. Compare two spoken pages in the same layout.
        const sameLayout = spoken && spoken.width === width && spoken.height === height;
        const newSession = !spoken || spoken.session !== session;
        const inView = visible && x >= 0 && x < width && y >= 0 && y < height;
        const leftViewport = scrolling && spoken?.inView && spoken.scrollY === scrollY && !inView;
        const crossed = !newSession && sameLayout && spoken.page !== page;
        spoken = {session, width, height, page, inView, scrollY};
        if (!(align || crossed || (!newSession && sameLayout && leftViewport)) || inView) return null;

        // Use the navigator's resource progression so its native pager and the WebView stay in sync.
        if (scrolling) return Math.max(0, (scrollY + rect.top) / scroller.scrollHeight);
        const count = Math.max(1, Math.round(scroller.scrollWidth / width));
        const rightOrigin = scrollX < 0 || window.getComputedStyle(scroller).direction === "rtl";
        const index = rightOrigin ? count - 1 + page : page;
        return (rtl ? count - 1 - index : index) / count;
    }

    return {hit, follow, anchor, visibleAnchor, sentenceRange, sentenceRects};
}
