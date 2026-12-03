(() => {
    const pages = [];
    let channel;
    let speech;
    let current = -1;
    let renderPending = false;
    let destination;
    let width;
    let jumpY;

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

    function report(index) {
        if (index !== current) {
            current = index;
            send("position", {page: index});
        }
    }

    function size(page) {
        const scale = width / page.width;
        page.section.style.height = (page.height * scale) + "px";
        if (page.frame) {
            page.frame.style.width = page.width + "px";
            page.frame.style.height = page.height + "px";
            page.frame.style.transform = "scale(" + scale + ")";
        }
    }

    function setViewport(page, w, h) {
        if (!(Number.isFinite(w) && w > 0 && Number.isFinite(h) && h > 0)) return;
        if (w === page.width && h === page.height) return;
        const anchor = pages[pageAt(scrollY)];
        const offset = scrollY - topOf(anchor);
        page.width = w;
        page.height = h;
        size(page);
        if (page.index < anchor.index) {
            const keepJump = scrollY === jumpY;
            scrollTo(0, topOf(anchor) + offset);
            if (keepJump) jumpY = scrollY;
        }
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

    function renderSpeech(page) {
        page.highlight.replaceChildren();
        if (page.index !== speech?.page || !page.tools) return;
        page.highlight.style.setProperty("--speech-color", speech.color);
        const rects = page.tools.sentenceRects(speech.selector, speech.quote, speech.before);
        const scale = width / page.width;
        for (const rect of rects) {
            const box = document.createElement("div");
            Object.assign(box.style, {left: rect.left * scale + "px", top: rect.top * scale + "px",
                width: rect.width * scale + "px", height: rect.height * scale + "px"});
            page.highlight.append(box);
        }
    }

    function align(page, fragment) {
        const doc = page.frame?.contentDocument;
        const target = fragment && doc?.getElementById(fragment);
        scrollTo(0, topOf(page) + (target ? target.getBoundingClientRect().top * width / page.width : 0));
        jumpY = scrollY;
        report(page.index);
    }

    function load(page) {
        if (page.frame) return;
        const frame = document.createElement("iframe");
        frame.title = page.title || "Page " + (page.index + 1);
        frame.sandbox = "allow-same-origin";
        frame.scrolling = "no";
        frame.src = page.url;
        page.frame = frame;
        frame.addEventListener("load", () => {
            const doc = frame.contentDocument;
            if (page.frame !== frame || !doc?.documentElement) return;
            readViewport(page, doc);
            page.tools = createBookreaderSpeech(frame.contentWindow, doc);
            doc.addEventListener("click", event => {
                const link = event.target.closest?.("a[href], a[*|href]");
                if (link) {
                    event.preventDefault();
                    const href = link.getAttribute("href") || link.getAttributeNS("http://www.w3.org/1999/xlink", "href");
                    try { send("link", {href: new URL(href, doc.baseURI).href}); } catch (_) { /* Invalid link */ }
                } else if (doc.getSelection()?.isCollapsed !== false) {
                    send("tap", {page: page.index, hit: page.tools.hit(event.clientX, event.clientY)});
                }
            });
            renderSpeech(page);
            if (destination?.page === page.index) {
                align(page, destination.fragment);
                destination = null;
            }
            schedule();
        });
        size(page);
        page.section.prepend(frame);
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
            page.frame.remove();
            page.frame = null;
            page.tools = null;
            page.highlight.replaceChildren();
            loaded.delete(page);
        }
        if (!destination && scrollY !== jumpY) {
            jumpY = undefined;
            const end = scrollY > 0 && scrollY + innerHeight + 1 >= document.documentElement.scrollHeight;
            report(end ? pages.length - 1 : pageAt(scrollY === 0 ? 0 : scrollY + innerHeight / 3));
        }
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
        destination = page.tools ? null : target;
        align(page, target.fragment);
        load(page);
        schedule();
    }

    addEventListener("message", event => {
        if (channel || !event.ports[0]) return;
        channel = event.ports[0];
        const config = JSON.parse(event.data);
        width = document.documentElement.clientWidth;
        speech = config.speech;
        for (const [index, entry] of config.pages.entries()) {
            const section = document.createElement("section");
            const highlight = document.createElement("div");
            highlight.className = "speech";
            highlight.setAttribute("aria-hidden", "true");
            section.append(highlight);
            const page = {...entry, index, section, highlight, width: 800, height: 1100};
            size(page);
            pages.push(page);
            document.body.append(section);
        }
        channel.onmessage = event => {
            const {type, value} = JSON.parse(event.data);
            if (type === "go") go(value);
            if (type === "speech") {
                const previous = speech?.page;
                speech = value;
                const affected = new Set([pages[previous], pages[speech?.page]]);
                for (const page of affected) if (page) renderSpeech(page);
            }
        };
        go(config.destination);
        send("ready");
    });

    addEventListener("scroll", schedule, {passive: true});
    addEventListener("resize", () => {
        if (!pages.length) return;
        const anchor = pages[pageAt(scrollY)];
        const relativeOffset = (scrollY - topOf(anchor)) / width;
        const keepJump = scrollY === jumpY;
        width = document.documentElement.clientWidth;
        for (const page of pages) size(page);
        scrollTo(0, topOf(anchor) + relativeOffset * width);
        if (keepJump) jumpY = scrollY;
        for (const page of loaded) renderSpeech(page);
        schedule();
    });
})();
