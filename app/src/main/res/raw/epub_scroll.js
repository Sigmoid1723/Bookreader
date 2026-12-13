(() => {
    const pages = [];
    let channel;
    let speech;
    let listening;
    let search = {};
    let userHighlights = {};
    let fixed;
    let style;
    let ready = false;
    let positionTimer;
    let spoken;
    let jumpTarget;
    let renderPending = false;
    let destination;
    let width;
    let jumpY;
    let programmaticScrollY = null;
    let scrollAnimId = null;
    let lastUserScrollSent = 0;
    let lastCenteredKey = null;

    function cancelSmoothScroll() {
        if (scrollAnimId !== null) {
            cancelAnimationFrame(scrollAnimId);
            scrollAnimId = null;
        }
    }

    function setScrollY(y) {
        cancelSmoothScroll();
        scrollTo(0, Math.max(0, y));
        programmaticScrollY = Math.round(scrollY);
    }

    function smoothScrollTo(targetY, animate) {
        cancelSmoothScroll();
        const maxScroll = Math.max(0, document.documentElement.scrollHeight - innerHeight);
        const clamped = Math.max(0, Math.min(maxScroll, targetY));
        const startY = scrollY;
        const delta = clamped - startY;
        if (Math.abs(delta) < 2 || !animate || Math.abs(delta) > innerHeight * 1.5) {
            setScrollY(clamped);
            return;
        }
        const duration = 220;
        const startTime = performance.now();
        function step(now) {
            const t = Math.min(1, (now - startTime) / duration);
            const eased = 1 - Math.pow(1 - t, 3);
            scrollTo(0, startY + delta * eased);
            programmaticScrollY = Math.round(scrollY);
            if (t < 1) {
                scrollAnimId = requestAnimationFrame(step);
            } else {
                scrollAnimId = null;
                scrollTo(0, clamped);
                programmaticScrollY = Math.round(scrollY);
                schedule();
            }
        }
        scrollAnimId = requestAnimationFrame(step);
    }

    function visibleViewport() {
        const top = Math.max(0, Number(speech?.topInset) || 0);
        const bottom = Math.max(top + 1, innerHeight - Math.max(0, Number(speech?.bottomInset) || 0));
        return {top, bottom, height: bottom - top, center: (top + bottom) / 2};
    }

    function send(type, details = {}) {
        channel.postMessage(JSON.stringify({type, ...details}));
    }

    function topOf(page) {
        return page.section.getBoundingClientRect().top + scrollY;
    }

    function pageAt(y) {
        let first = 0, last = pages.length - 1;
        while (first < last) {
            const middle = Math.ceil((first + last) / 2);
            if (topOf(pages[middle]) <= y) first = middle;
            else last = middle - 1;
        }
        return first;
    }

    function visiblePosition(bookmark = false) {
        if (!pages.length) return null;
        const atEnd = scrollY + innerHeight + 1 >= document.documentElement.scrollHeight;
        const fixedEnd = fixed && scrollY > 0 && atEnd;
        const index = jumpY === scrollY ? jumpTarget.page
            : fixedEnd ? pages.length - 1 : pageAt(fixed && scrollY > 0 ? scrollY + innerHeight / 3 : scrollY);
        const page = pages[index];
        if (fixed) return {page: index};
        const top = topOf(page);
        const offset = Math.max(0, scrollY - top);
        return {
            page: index, offset, width, font: style.size, family: style.family,
            lineHeight: style.lineHeight, marginPx: style.marginPx,
            fragment: jumpY === scrollY ? jumpTarget.fragment : undefined,
            progression: Math.min(1, offset / page.height),
            atEnd: atEnd && !!pages[pages.length - 1].tools,
            anchor: page.tools?.visibleAnchor(offset, scrollY + innerHeight - top, bookmark),
        };
    }

    function report() {
        clearTimeout(positionTimer);
        if (!ready || destination) return;
        positionTimer = setTimeout(() => {
            const position = visiblePosition();
            if (position) send("position", position);
        }, fixed ? 0 : 120);
    }

    function size(page) {
        const scale = fixed ? width / page.width : 1;
        page.section.style.height = (page.height * scale) + "px";
        if (page.frame) {
            page.frame.style.width = (fixed ? page.width : width) + "px";
            page.frame.style.height = page.height + "px";
            page.frame.style.transform = fixed ? "scale(" + scale + ")" : "";
        }
    }

    function setViewport(page, w, h) {
        if (!(Number.isFinite(w) && w > 0 && Number.isFinite(h) && h > 0)) return;
        if (w === page.width && h === page.height) return;
        const keepJump = scrollY === jumpY;
        // The viewport can round onto the preceding section while a jump is at a chapter boundary.
        const anchor = pages[keepJump ? jumpTarget.page : pageAt(scrollY)];
        const offset = scrollY - topOf(anchor);
        page.width = w;
        page.height = h;
        size(page);
        if (page.index < anchor.index) setScrollY(topOf(anchor) + offset);
        if (keepJump) jumpY = scrollY;
    }

    function applyStyle(page) {
        page.style.textContent = `
            html, body {
                background: ${style.background} !important;
                color: ${style.foreground} !important;
                overflow-x: clip !important;
                touch-action: pan-y;
            }
            html { font-size: ${style.size}% !important; text-size-adjust: none; }
            img, svg, video { max-width: 100%; }
            img, video { object-fit: contain; }
            ${style.family ? `
                @font-face { font-family: "${style.family}"; src: url("${style.fontUrl}"); }
                :root { font-family: "${style.family}", ${style.fontFallback} !important; }
                body, dd, div, dt, li, p, :is(b, cite, em, i, span, strong):not([lang]) {
                    font-family: inherit !important;
                }
            ` : ""}
            ${style.lineHeight != null ? `
                :root { line-height: ${style.lineHeight} !important; }
                body, dd, div, dt, li, p { line-height: inherit !important; }
            ` : ""}
            ${style.marginPx != null ? `
                body {
                    box-sizing: border-box !important;
                    margin-left: 0 !important;
                    margin-right: 0 !important;
                    padding-left: ${style.marginPx}px !important;
                    padding-right: ${style.marginPx}px !important;
                }
            ` : ""}
            ${style.sepia ? `
                body *:not(a) { color: inherit !important; background-color: transparent !important; }
                img, svg { background-color: transparent !important; mix-blend-mode: multiply; }
            ` : ""}
        `;
    }

    function measure(page) {
        const frame = page.frame;
        const doc = frame.contentDocument;
        // Measure the chapter itself, without a viewport-height minimum or a nested scroll area.
        frame.style.height = "1px";
        const height = Math.max(doc.documentElement.scrollHeight, doc.body?.scrollHeight || 0, 1);
        setViewport(page, width, height);
        frame.style.height = page.height + "px";
    }

    function readViewport(page, doc) {
        const svg = doc.documentElement.viewBox?.baseVal;
        const image = doc.images?.[0];
        const viewport = doc.querySelector('meta[name="viewport" i]')?.content || "";
        const value = key => Number(viewport.match(new RegExp("(?:^|[,;\\s])" + key + "\\s*=\\s*([0-9.]+)", "i"))?.[1]);
        if (svg?.width > 0 && svg?.height > 0) setViewport(page, svg.width, svg.height);
        else if (image?.src === page.frame.src) setViewport(page, image.naturalWidth, image.naturalHeight);
        else setViewport(page, value("width"), value("height"));
    }

    function renderSpeech(page, force = false) {
        if (!page.frame) return;
        const details = !search.active && page.index === speech?.page ? speech : null;
        const key = details && JSON.stringify([details.selector, details.quote, details.before, details.color]);
        if (!force && page.speechKey === key) return;
        page.speechKey = key;
        page.highlight.textContent = "";
        if (!details || !page.tools) return;
        page.highlight.style.setProperty("--speech-color", details.color);
        drawQuote(page, page.highlight, details);
    }

    function renderSearch(page) {
        page.searchHighlight.textContent = "";
        if (page.tools && search.match?.page === page.index)
            drawQuote(page, page.searchHighlight, search.match);
    }

    function renderUserHighlights(page) {
        page.userHighlightsLayer.textContent = "";
        page.highlightHits = [];
        const list = userHighlights[page.index];
        if (!list?.length || !page.tools) return;
        const bodyIndex = page.tools.indexBody();
        if (!bodyIndex) return;
        const scale = fixed ? width / page.width : 1;
        const boxes = document.createDocumentFragment();
        for (const item of list) {
            const rects = page.tools.highlightRects(item, bodyIndex);
            for (let i = 0; i < rects.length; i++) {
                const rect = rects[i];
                const box = document.createElement("div");
                box.className = "br-hl"
                    + (i === 0 ? " br-hl-start" : "")
                    + (i === rects.length - 1 ? " br-hl-end" : "")
                    + (item.hasNote ? " br-hl-note" : "");
                Object.assign(box.style, {
                    left: rect.left * scale + "px",
                    top: rect.top * scale + "px",
                    width: rect.width * scale + "px",
                    height: rect.height * scale + "px",
                });
                box.style.setProperty("--br-ink", item.inkColor);
                box.style.setProperty("--br-line", item.lineColor);
                box.style.setProperty("--br-cap", item.capColor);
                box.style.setProperty("--br-page", item.pageColor);
                boxes.append(box);
                page.highlightHits.push({
                    id: item.id,
                    left: rect.left,
                    top: rect.top,
                    right: rect.right,
                    bottom: rect.bottom,
                });
            }
        }
        page.userHighlightsLayer.append(boxes);
    }

    function setUserHighlights(list) {
        userHighlights = {};
        if (Array.isArray(list)) {
            for (const item of list) {
                if (item.page < 0) continue;
                if (!userHighlights[item.page]) userHighlights[item.page] = [];
                userHighlights[item.page].push(item);
            }
        }
    }

    function drawQuote(page, layer, details) {
        const rects = details.occurrence != null ? page.tools.searchRange(details)?.getClientRects() || []
            : page.tools.sentenceRects(details.selector, details.quote, details.before);
        const scale = fixed ? width / page.width : 1;
        for (const rect of rects) {
            const box = document.createElement("div");
            Object.assign(box.style, {left: rect.left * scale + "px", top: rect.top * scale + "px",
                width: rect.width * scale + "px", height: rect.height * scale + "px"});
            layer.append(box);
        }
    }

    function align(page, target) {
        const doc = page.frame?.contentDocument;
        const fragment = target.fragment &&
            (doc?.getElementById(target.fragment) || doc?.getElementsByName?.(target.fragment)?.[0]);
        const quote = target.highlightStart != null && target.highlightLength != null
            ? page.tools?.highlightRange(target)
            : target.bookmarkOffset != null ? page.tools?.bookmarkRange(target.selector, target.bookmarkOffset)
            : target.occurrence != null ? page.tools?.searchRange(target)
            : target.quote && page.tools?.sentenceRange(target.selector, target.quote, target.before);
        const element = !fragment && target.selector && queryAnchor(doc, target.selector);
        const scale = fixed ? width / page.width : 1;
        let offset = 0;
        if (fragment) offset = fragment.getBoundingClientRect().top * scale;
        else if (!fixed && target.width === width && target.font === style.size && target.family === style.family &&
            (target.lineHeight ?? null) === (style.lineHeight ?? null) &&
            (target.marginPx ?? null) === (style.marginPx ?? null)) {
            offset = target.offset;
        } else if (quote) {
            if (target.narration) {
                const view = visibleViewport();
                const qr = quote.getBoundingClientRect();
                offset = (qr.top + qr.height / 2) * scale - view.center;
            } else {
                const isHighlight = target.highlightStart != null && target.highlightLength != null;
                const inset = isHighlight ? innerHeight * 0.35
                    : (target.bookmarkOffset != null || search.active ? innerHeight * 0.4 : 0);
                offset = quote.getBoundingClientRect().top * scale - inset;
                // A saved viewport can reflow while the previous chapter is still being measured.
                if (isHighlight || (target.bookmarkOffset != null && target.offset != null)) offset = Math.max(0, offset);
            }
        }
        else if (element) offset = element.getBoundingClientRect().top * scale;
        else if (!fixed) offset = (target.progression || 0) * page.height;
        setScrollY(topOf(page) + (Number.isFinite(offset) ? offset : 0));
        jumpY = scrollY;
        jumpTarget = target;
    }

    function queryAnchor(doc, selector) {
        try { return doc?.querySelector(selector); } catch (_) { return null; }
    }

    function spokenSentenceMetrics(page) {
        const scale = fixed ? width / page.width : 1;
        const rects = page.tools?.sentenceRects(speech.selector, speech.quote, speech.before) || [];
        let minTop = Infinity;
        let maxBottom = -Infinity;
        for (const rect of rects) {
            if (rect.height <= 0) continue;
            if (rect.top < minTop) minTop = rect.top;
            if (rect.bottom > maxBottom) maxBottom = rect.bottom;
        }
        if (minTop < Infinity && maxBottom > -Infinity) {
            const top = topOf(page) + minTop * scale;
            const bottom = topOf(page) + maxBottom * scale;
            return {top, bottom, height: bottom - top, center: (top + bottom) / 2};
        }
        const rect = spokenWordRect(page);
        if (!rect) return null;
        const top = topOf(page) + rect.top * scale;
        const bottom = topOf(page) + rect.bottom * scale;
        return {top, bottom, height: bottom - top, center: (top + bottom) / 2};
    }

    function followSpeech(alignSpeech) {
        if (search.active || !speech) {
            spoken = null;
            lastCenteredKey = null;
            return;
        }
        if (speech.follow === false) {
            return;
        }
        const page = pages[speech.page];
        if (!page) return;
        if (!page.tools) {
            go({...speech, narration: true});
            return;
        }
        const view = visibleViewport();
        const scale = fixed ? width / page.width : 1;
        const sentence = spokenSentenceMetrics(page);
        const sentenceKey = JSON.stringify([speech.page, speech.selector, speech.quote, speech.before]);
        const isNewSentence = sentenceKey !== lastCenteredKey;
        const tallSentence = Boolean(sentence && sentence.height > view.height * 0.85);
        let focusY;
        if (tallSentence) {
            const wordRect = spokenWordRect(page);
            focusY = wordRect ? topOf(page) + (wordRect.top + wordRect.height / 2) * scale : sentence.center;
        } else if (sentence) {
            focusY = sentence.center;
        } else {
            focusY = topOf(page);
        }
        if (alignSpeech || isNewSentence || tallSentence) {
            const maxScroll = Math.max(0, document.documentElement.scrollHeight - innerHeight);
            const targetY = Math.max(0, Math.min(maxScroll, focusY - view.center));
            lastCenteredKey = sentenceKey;
            if (Math.abs(scrollY - targetY) >= 2) {
                jumpY = undefined;
                smoothScrollTo(targetY, Boolean(speech.animate));
                schedule();
            }
        }
        spoken = {visible: true, scrollY};
    }

    function spokenWordRect(page) {
        return page.tools?.sentenceRange(speech.selector, speech.quote, speech.before, speech.offset)?.getBoundingClientRect();
    }

    window.bookreaderSpeechVisible = () => {
        const page = pages[speech?.page];
        const rect = page && spokenWordRect(page);
        if (search.active || !rect?.width) return false;
        const y = topOf(page) + rect.top;
        return y < scrollY + innerHeight && y + rect.height > scrollY;
    };

    window.bookreaderLocatorVisible = target => {
        if (!target) return false;
        const page = pages[target.page];
        if (!page) return false;
        if (fixed) {
            const top = topOf(page);
            const scale = width / page.width;
            const bottom = top + page.height * scale;
            return top < scrollY + innerHeight && bottom > scrollY;
        }
        if (!page.tools) return false;
        if (!target.quote) {
            const top = topOf(page);
            const bottom = top + page.height;
            return top < scrollY + innerHeight && bottom > scrollY;
        }
        const rect = page.tools.sentenceRange(target.selector, target.quote, target.before, target.offset)?.getBoundingClientRect();
        if (!rect?.width) return false;
        const y = topOf(page) + rect.top;
        return y < scrollY + innerHeight && y + rect.height > scrollY;
    };

    function finishNavigation(page) {
        if (destination?.page !== page.index) return;
        const target = destination;
        destination = null;
        align(page, target);
        if (target.narration && speech?.page === page.index) followSpeech(true);
        if (!ready) {
            ready = true;
            send("position", visiblePosition());
            send("ready");
        }
    }

    function load(page) {
        if (page.frame) return;
        const frame = document.createElement("iframe");
        frame.title = page.title || "Page " + (page.index + 1);
        frame.sandbox = "allow-same-origin";
        frame.scrolling = "no";
        frame.src = page.url;
        page.frame = frame;
        frame.addEventListener("load", async () => {
            const doc = frame.contentDocument;
            if (page.frame !== frame || !doc?.documentElement) return;
            if (fixed) {
                readViewport(page, doc);
            } else {
                page.style = doc.createElementNS("http://www.w3.org/1999/xhtml", "style");
                (doc.head || doc.documentElement).append(page.style);
                applyStyle(page);
                if (style.family) {
                    await doc.fonts.load(`16px "${style.family}"`).catch(() => {});
                    if (page.frame !== frame) return;
                }
                measure(page);
                if (doc.body) {
                    page.observer = new ResizeObserver(() => {
                        if (page.frame !== frame) return;
                        measure(page);
                        renderUserHighlights(page);
                        renderSpeech(page, true);
                        renderSearch(page);
                        schedule();
                    });
                    page.observer.observe(doc.body);
                }
            }
            page.tools = createBookreaderSpeech(frame.contentWindow, doc);
            doc.addEventListener("click", event => {
                const link = event.target.closest?.("a[href], a[*|href]");
                if (link) {
                    event.preventDefault();
                    const href = link.getAttribute("href") || link.getAttributeNS("http://www.w3.org/1999/xlink", "href");
                    try { send("link", {href: new URL(href, doc.baseURI).href, origin: visiblePosition()}); } catch (_) { /* Invalid link */ }
                } else if (doc.getSelection()?.isCollapsed !== false) {
                    const hitHighlight = page.highlightHits?.find(r =>
                        event.clientX >= r.left - 4 && event.clientX <= r.right + 4 &&
                        event.clientY >= r.top - 4 && event.clientY <= r.bottom + 4
                    );
                    send("tap", {
                        page: page.index,
                        hit: listening ? page.tools.hit(event.clientX, event.clientY) : null,
                        highlightId: hitHighlight ? hitHighlight.id : null,
                    });
                }
            });
            renderUserHighlights(page);
            renderSpeech(page, true);
            renderSearch(page);
            finishNavigation(page);
            schedule();
        });
        size(page);
        // Only the nearby pages need overlay nodes. Keep distant sections as spacers.
        const userHighlightsLayer = document.createElement("div");
        userHighlightsLayer.className = "user-highlights";
        userHighlightsLayer.setAttribute("aria-hidden", "true");
        const highlight = document.createElement("div");
        highlight.className = "speech";
        highlight.setAttribute("aria-hidden", "true");
        const searchHighlight = highlight.cloneNode();
        searchHighlight.className = "search-match";
        searchHighlight.style.setProperty("--speech-color", "rgba(255,179,0,.53)");
        page.section.append(frame, highlight, searchHighlight, userHighlightsLayer);
        Object.assign(page, {userHighlightsLayer, highlight, searchHighlight});
    }

    function render() {
        renderPending = false;
        if (!pages.length) return;
        // Keep the views near the viewport and keep the measured space for unloaded pages.
        const first = pageAt(Math.max(0, scrollY - innerHeight));
        const last = pageAt(scrollY + 2 * innerHeight);
        for (let index = first; index <= last; index++) {
            load(pages[index]);
            loaded.add(pages[index]);
        }
        for (const page of loaded) {
            if (page.index >= first && page.index <= last) continue;
            if (destination?.page === page.index) continue;
            page.observer?.disconnect();
            page.observer = null;
            page.style = null;
            page.frame.remove();
            page.frame = null;
            page.tools = null;
            page.section.textContent = "";
            page.userHighlightsLayer = page.highlight = page.searchHighlight = null;
            page.highlightHits = null;
            loaded.delete(page);
        }
        if (scrollY !== jumpY) jumpY = undefined;
        report();
    }

    const loaded = new Set();
    function schedule() {
        if (!renderPending) {
            renderPending = true;
            requestAnimationFrame(render);
        }
    }

    function go(target) {
        const page = pages[target.page];
        if (!page) return;
        destination = target;
        if (page.tools) finishNavigation(page);
        else {
            align(page, target);
            load(page);
            loaded.add(page);
        }
        schedule();
    }

    addEventListener("message", event => {
        if (channel || !event.ports[0]) return;
        channel = event.ports[0];
        const config = JSON.parse(event.data);
        width = document.documentElement.clientWidth;
        speech = config.speech;
        listening = config.listening;
        setUserHighlights(config.highlights);
        fixed = config.fixed;
        style = config.style;
        document.documentElement.classList.toggle("fixed", fixed);
        if (!fixed) document.documentElement.style.background = style.background;
        window.bookreaderPosition = visiblePosition;
        window.bookreaderSelectedText = () => {
            for (const page of loaded) {
                const text = page.frame?.contentDocument?.getSelection?.()?.toString();
                if (text && text.trim()) return text;
            }
            return window.getSelection?.()?.toString() || "";
        };
        window.bookreaderSelectionAnchor = () => {
            for (const page of loaded) {
                const sel = page.frame?.contentDocument?.getSelection?.();
                if (sel && !sel.isCollapsed && sel.toString().trim()) {
                    const anchor = page.tools?.selectionAnchor?.();
                    if (anchor) return JSON.stringify({...anchor, page: page.index});
                }
            }
            return "";
        };
        window.bookreaderClearSelection = () => {
            window.getSelection?.()?.removeAllRanges();
            for (const page of loaded) {
                page.frame?.contentDocument?.getSelection?.()?.removeAllRanges();
            }
        };
        const sections = document.createDocumentFragment();
        const initialHeight = fixed ? 1100 : innerHeight;
        for (const [index, entry] of config.pages.entries()) {
            const section = document.createElement("section");
            const page = {
                ...entry, index, section, width: fixed ? 800 : width, height: initialHeight,
            };
            size(page);
            pages.push(page);
            sections.append(section);
        }
        document.body.append(sections);
        channel.onmessage = event => {
            const {type, value} = JSON.parse(event.data);
            if (type === "go") go(value);
            if (type === "listening") listening = value;
            if (type === "highlights") {
                setUserHighlights(value);
                for (const page of loaded) renderUserHighlights(page);
            }
            if (type === "search") {
                if (!value.active && !value.match && !search.active && !search.match) return;
                search = value;
                if (search.active && destination?.narration) destination = null;
                if (search.active) cancelSmoothScroll();
                spoken = null;
                lastCenteredKey = null;
                for (const page of loaded) {
                    renderSpeech(page);
                    renderSearch(page);
                }
            }
            if (type === "cancelScroll") {
                cancelSmoothScroll();
                programmaticScrollY = null;
            }
            if (type === "speech") {
                const previous = speech?.page;
                speech = value;
                const affected = new Set([pages[previous], pages[speech?.page]]);
                for (const page of affected) if (page) renderSpeech(page);
                followSpeech(Boolean(speech?.align));
            }
            if (type === "style" && !fixed) {
                style = value;
                document.documentElement.style.background = style.background;
                for (const page of loaded) if (page.style) applyStyle(page);
            }
        };
        if (pages.length) go(config.destination);
        else send("ready");
    });

    addEventListener("click", () => {
        if (ready && !window.bookreaderSelectedText?.().trim()) send("tap");
    });
    addEventListener("touchstart", () => {
        cancelSmoothScroll();
        programmaticScrollY = null;
    }, {passive: true});
    addEventListener("wheel", () => {
        cancelSmoothScroll();
        programmaticScrollY = null;
    }, {passive: true});
    addEventListener("scroll", () => {
        if (programmaticScrollY !== null && Math.abs(Math.round(scrollY) - programmaticScrollY) <= 1) {
            schedule();
            return;
        }
        if (ready && !destination) {
            cancelSmoothScroll();
            programmaticScrollY = null;
            const now = Date.now();
            if (now - lastUserScrollSent >= 180) {
                lastUserScrollSent = now;
                send("userScroll");
            }
        }
        schedule();
    }, {passive: true});
    addEventListener("resize", () => {
        if (!pages.length) return;
        const keepJump = scrollY === jumpY;
        const anchor = pages[keepJump ? jumpTarget.page : pageAt(scrollY)];
        const relativeOffset = (scrollY - topOf(anchor)) / width;
        width = document.documentElement.clientWidth;
        for (const page of pages) size(page);
        if (!fixed) for (const page of loaded) if (page.tools) measure(page);
        setScrollY(topOf(anchor) + relativeOffset * width);
        if (keepJump) jumpY = scrollY;
        for (const page of loaded) {
            renderUserHighlights(page);
            renderSpeech(page, true);
            renderSearch(page);
        }
        if (speech && speech.follow !== false && !search.active) followSpeech(true);
        schedule();
    });
})();
