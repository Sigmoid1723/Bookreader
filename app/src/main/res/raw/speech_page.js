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

    function visibleAnchor(top, bottom, bookmark = false, selector) {
        const root = selector ? document.querySelector(selector) : document.body;
        if (!root) return null;
        const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
        const range = document.createRange();
        while (walker.nextNode()) {
            const node = walker.currentNode;
            if (!node.data.trim() || node.parentElement.closest("script,style")) continue;
            range.selectNodeContents(node);
            const bounds = range.getBoundingClientRect();
            if (bounds.bottom <= top || bounds.top >= bottom) continue;
            for (const rect of range.getClientRects()) {
                const left = Math.max(0, rect.left), right = Math.min(window.innerWidth, rect.right);
                if (rect.bottom <= top || rect.top >= bottom || right <= left) continue;
                const y = (Math.max(top, rect.top) + Math.min(bottom, rect.bottom)) / 2;
                const rtl = window.getComputedStyle(node.parentElement).direction === "rtl";
                const inset = Math.min(1, (right - left) / 2);
                const match = hit(rtl ? right - inset : left + inset, y);
                if (!match) continue;
                const start = Math.max(0, match.offset);
                if (bookmark) return {selector: match.selector, offset: start, highlight: match.text.slice(start, start + 100)};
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
        const start = word == null ? cached.start : cached.start + Math.min(Math.max(word, 0), quote.length - 1);
        return indexedRange(cached.index, start, word == null ? quote.length : 1);
    }

    function indexedRange({nodes, offsets}, start, length) {
        const rawStart = offsets[start], rawEnd = offsets[start + length - 1];
        const first = nodes.find(n => rawStart >= n.start && rawStart < n.start + n.node.length);
        const last = nodes.find(n => rawEnd >= n.start && rawEnd < n.start + n.node.length);
        if (!first || !last) return null;
        const range = document.createRange();
        range.setStart(first.node, rawStart - first.start);
        range.setEnd(last.node, rawEnd - last.start + 1);
        return range;
    }

    function bookmarkRange(selector, offset) {
        const block = selector && document.querySelector(selector);
        return block ? indexedRange(indexText(block), offset, 1) : null;
    }

    function searchRange(target) {
        const body = document.body || document.documentElement;
        if (!target.quote || !body) return null;
        const index = indexText(body);
        const quote = target.quote;
        const before = target.before?.trimEnd();
        const after = target.after?.trimStart();
        let occurrence = 0;
        let orderedStart = -1;
        let contextStart = -1;
        let contextScore = 0;
        let tied = false;
        for (let start = index.text.indexOf(quote); start >= 0;
            start = index.text.indexOf(quote, start + quote.length)) {
            if (occurrence++ === target.occurrence) orderedStart = start;
            const matchesBefore = before && index.text.slice(Math.max(0, start - before.length - 1), start).trimEnd().endsWith(before);
            const matchesAfter = after && index.text.slice(start + quote.length, start + quote.length + after.length + 1).trimStart().startsWith(after);
            const score = Number(Boolean(matchesBefore)) + Number(Boolean(matchesAfter));
            if (score > contextScore) {
                contextStart = start;
                contextScore = score;
                tied = false;
            } else if (score === contextScore) {
                tied = true;
            }
        }
        const start = contextScore > 0 && !tied ? contextStart : orderedStart;
        return start < 0 ? null : indexedRange(index, start, quote.length);
    }

    function searchPage(target, rtl) {
        const range = searchRange(target);
        const rect = range?.getClientRects()[0];
        const progression = pageProgression(rect, rtl);
        if (progression == null) return null;
        const node = range.commonAncestorContainer;
        const block = node.nodeType === Node.ELEMENT_NODE ? node : node.parentElement;
        // The search snippet spans the chapter. Readium resolves a decoration inside
        // this element, so supply context from the exact DOM range within that element.
        const prefix = range.cloneRange();
        prefix.selectNodeContents(block);
        prefix.setEnd(range.startContainer, range.startOffset);
        const suffix = range.cloneRange();
        suffix.selectNodeContents(block);
        suffix.setStart(range.endContainer, range.endOffset);
        const quote = range.toString();
        const before = prefix.toString();
        return {
            selector: selectorFor(block),
            text: {
                highlight: quote,
                before: before.includes(quote) ? before : before.slice(-80),
                after: suffix.toString().slice(0, 80),
            },
            progression,
        };
    }

    function pageProgression(rect, rtl) {
        if (!rect || !innerWidth) return null;
        const scroller = document.scrollingElement;
        const count = Math.max(1, Math.round(scroller.scrollWidth / innerWidth));
        const column = Math.floor((scrollX + rect.left + rect.width / 2) / innerWidth);
        const fromRight = scrollX < 0 || window.getComputedStyle(scroller).direction === "rtl";
        const index = fromRight ? count - 1 + column : column;
        return Math.max(0, Math.min(1, (rtl ? count - 1 - index : index) / count));
    }

    function sentenceRects(selector, quote, before) {
        return Array.from(sentenceRange(selector, quote, before)?.getClientRects() || []);
    }

    function wordVisible(selector, quote, before, offset) {
        const rect = sentenceRange(selector, quote, before, offset)?.getBoundingClientRect();
        return !!rect?.width && rect.right > 0 && rect.left < innerWidth && rect.bottom > 0 && rect.top < innerHeight;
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

    function bookmarkPage(selector, offset, rtl) {
        return pageProgression(bookmarkRange(selector, offset)?.getClientRects()[0], rtl);
    }

    function indexBody() {
        const body = document.body || document.documentElement;
        return body ? indexText(body) : null;
    }

    function rangeToIndexedSpan(range, bodyIndex) {
        let minRaw = Infinity;
        let maxRaw = -1;
        for (const entry of bodyIndex.nodes) {
            const node = entry.node;
            let intersects = false;
            try {
                intersects = range.intersectsNode(node);
            } catch (_) {
                intersects = false;
            }
            if (!intersects) continue;
            const localStart = node === range.startContainer ? range.startOffset : 0;
            const localEnd = node === range.endContainer ? range.endOffset : node.length;
            if (localEnd <= localStart) continue;
            const rawStart = entry.start + localStart;
            const rawEnd = entry.start + localEnd;
            if (rawStart < minRaw) minRaw = rawStart;
            if (rawEnd > maxRaw) maxRaw = rawEnd;
        }
        if (minRaw === Infinity || maxRaw <= minRaw) return null;
        let start = bodyIndex.offsets.findIndex(o => o >= minRaw);
        if (start < 0) return null;
        let end = bodyIndex.offsets.findIndex(o => o >= maxRaw);
        if (end < 0) end = bodyIndex.offsets.length;
        while (start < end && bodyIndex.text[start] === " ") start++;
        while (end > start && bodyIndex.text[end - 1] === " ") end--;
        return end > start ? {start, end} : null;
    }

    function selectionAnchor() {
        const sel = document.getSelection?.();
        if (!sel || sel.isCollapsed || sel.rangeCount === 0) return null;
        const range = sel.getRangeAt(0);
        const body = document.body || document.documentElement;
        if (!body) return null;
        const bodyIndex = indexText(body);
        if (!bodyIndex.text.length) return null;
        const span = rangeToIndexedSpan(range, bodyIndex);
        if (!span) return null;
        const bodyQuote = bodyIndex.text.slice(span.start, span.end);
        if (!bodyQuote) return null;
        const rawSel = sel.toString();
        const quote = rawSel.replace(/[ \t\r\f]+/g, " ").replace(/ ?\n ?/g, "\n").replace(/\n{3,}/g, "\n\n").trim() || bodyQuote;
        const before = bodyIndex.text.slice(Math.max(0, span.start - 64), span.start);
        const after = bodyIndex.text.slice(span.end, Math.min(bodyIndex.text.length, span.end + 64));

        let occurrence = 0;
        for (let pos = bodyIndex.text.indexOf(bodyQuote); pos >= 0 && pos < span.start;
            pos = bodyIndex.text.indexOf(bodyQuote, pos + 1)) {
            occurrence++;
        }

        const common = range.commonAncestorContainer;
        let block = common.nodeType === Node.ELEMENT_NODE ? common : common.parentElement;
        while (block && block.parentElement && block !== body &&
            window.getComputedStyle(block).display.startsWith("inline")) {
            block = block.parentElement;
        }
        if (!block || !body.contains(block)) block = body;

        const prefix = range.cloneRange();
        prefix.selectNodeContents(block);
        prefix.setEnd(range.startContainer, range.startOffset);
        const suffix = range.cloneRange();
        suffix.selectNodeContents(block);
        suffix.setStart(range.endContainer, range.endOffset);
        const domQuote = range.toString();
        const domBeforeFull = prefix.toString();
        const domBefore = domBeforeFull.includes(domQuote) ? domBeforeFull.slice(-160) : domBeforeFull.slice(-80);
        const domAfter = suffix.toString().slice(0, 80);

        const rect = range.getClientRects()[0] || range.getBoundingClientRect();
        const scroller = document.scrollingElement;
        const progression = rect && scroller && scroller.scrollHeight > 0
            ? Math.max(0, Math.min(1, (scrollY + rect.top) / scroller.scrollHeight))
            : 0;

        return {
            selector: selectorFor(block),
            start: span.start,
            length: span.end - span.start,
            occurrence,
            quote,
            bodyQuote,
            before,
            after,
            domQuote,
            domBefore,
            domAfter,
            progression,
        };
    }

    function highlightRange(target, cachedBodyIndex) {
        if (!target) return null;
        const bodyIndex = cachedBodyIndex || indexBody();
        if (!bodyIndex || !bodyIndex.text.length) return null;
        const start = target.start ?? target.highlightStart;
        const length = target.length ?? target.highlightLength;
        const bodyQuote = target.bodyQuote || target.highlightBodyQuote || target.quote;
        if (start != null && length > 0 && start >= 0 && start + length <= bodyIndex.text.length) {
            const slice = bodyIndex.text.slice(start, start + length);
            if (!bodyQuote || slice === bodyQuote) {
                return indexedRange(bodyIndex, start, length);
            }
        }
        if (bodyQuote) {
            const matched = searchRange({
                quote: bodyQuote,
                before: target.before,
                after: target.after,
                occurrence: target.occurrence ?? target.highlightOccurrence ?? 0,
            });
            if (matched) return matched;
        }
        if (target.quote) {
            return sentenceRange(target.selector, target.quote, target.before);
        }
        return null;
    }

    function highlightRects(target, cachedBodyIndex) {
        const range = highlightRange(target, cachedBodyIndex);
        if (!range) return [];
        return Array.from(range.getClientRects()).filter(r => r.width > 0 && r.height > 0);
    }

    function highlightPage(target, rtl) {
        return pageProgression(highlightRange(target)?.getClientRects()[0], rtl);
    }

    return {hit, follow, anchor, visibleAnchor, sentenceRange, sentenceRects, searchRange, searchPage,
        bookmarkRange, bookmarkPage, wordVisible, indexBody, selectionAnchor, highlightRange,
        highlightRects, highlightPage};
}
