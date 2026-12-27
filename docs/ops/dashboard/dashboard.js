// The custom elements behind index.html. One classic script and the DOM; no framework, no bundler.
// Not a module: Chromium and WebKit refuse `type="module"` from a file:// origin, and Firefox alone allows it.
//
// Data comes from two globals: `EJ_LINKS` (links.js, generated from the Markdown) and `EJ_STATUS`
// (status.js, written by scripts/ej.sh). status.js is gitignored and may be absent, so every read
// of it tolerates `undefined` and says what to run instead of throwing.

const SITES = {
  staging: { url: "https://staging.event-junkie.de/", node: "10.10.1.1", host: "staging.event-junkie.de" },
  production: { url: "https://event-junkie.de/", node: "10.10.0.1", host: "event-junkie.de" },
};
const FORWARD_LABELS = { importer: "Importer API", bff: "BFF API", openobserve: "OpenObserve" };
const STALE_AFTER_MS = 60 * 60 * 1000;

const status = () => (typeof window.EJ_STATUS === "object" && window.EJ_STATUS) || null;
const links = () => (typeof window.EJ_LINKS === "object" && window.EJ_LINKS) || null;

// Up and down differ by shape as well as colour: a filled dot answers, a hollow ring does not.
const DOT = "inline-block size-2.5 shrink-0 rounded-full";
const DOT_UP = `${DOT} bg-emerald-500`;
const DOT_DOWN = `${DOT} ring-2 ring-inset ring-red-500`;
const DOT_UNKNOWN = `${DOT} bg-muted-foreground/30`;

function el(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text !== undefined) node.textContent = text;
  return node;
}

// A dot that asks the port itself. `no-cors` from a file:// origin yields an opaque response when
// something answers and a rejection when nothing listens, which is all a dot needs to know.
class Dot extends HTMLElement {
  static get observedAttributes() {
    return ["url"];
  }
  connectedCallback() {
    this.className = DOT_UNKNOWN;
    this.title = "not probed";
    this.probe();
    this.timer = setInterval(() => this.probe(), 15000);
  }
  disconnectedCallback() {
    clearInterval(this.timer);
  }
  attributeChangedCallback() {
    if (this.isConnected) this.probe();
  }
  async probe() {
    const url = this.getAttribute("url");
    if (!url) return;
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 2500);
    try {
      await fetch(url, { mode: "no-cors", cache: "no-store", signal: controller.signal });
      this.paint(true);
    } catch {
      this.paint(false);
    } finally {
      clearTimeout(timeout);
    }
  }
  paint(up) {
    this.className = up ? DOT_UP : DOT_DOWN;
    this.title = up ? "answers" : "nothing listens — run scripts/ej.sh up";
    this.dataset.state = up ? "up" : "down";
  }
}

// A command with a copy button. The clipboard API needs a secure context; file:// counts as one.
class Command extends HTMLElement {
  connectedCallback() {
    const command = this.getAttribute("command") || "";
    const label = this.getAttribute("label") || "";
    this.className = "flex min-w-0 items-center gap-3 rounded-xl border bg-card px-4 py-3 shadow-sm";
    const text = el("div", "min-w-0 flex-1 space-y-1");
    if (label) text.appendChild(el("div", "text-xs font-medium text-muted-foreground", label));
    const code = el("code", "block truncate font-mono text-sm", command);
    code.title = command;
    text.appendChild(code);
    this.appendChild(text);
    this.appendChild(copyButton(command));
  }
}

function copyButton(text) {
  const button = el(
    "button",
    "shrink-0 cursor-pointer rounded-md border bg-background px-2 py-1 text-xs font-medium text-muted-foreground hover:bg-accent hover:text-accent-foreground",
    "copy",
  );
  button.type = "button";
  button.addEventListener("click", async () => {
    try {
      await navigator.clipboard.writeText(text);
      button.textContent = "copied";
    } catch {
      button.textContent = "select and copy";
    }
    setTimeout(() => (button.textContent = "copy"), 1500);
  });
  return button;
}

class Freshness extends HTMLElement {
  connectedCallback() {
    const s = status();
    if (!s || !s.generatedAt) {
      this.textContent = "no status.js yet — run scripts/ej.sh status";
      return;
    }
    const age = Date.now() - Date.parse(s.generatedAt);
    const minutes = Math.round(age / 60000);
    const when = minutes < 1 ? "just now" : minutes < 60 ? `${minutes} min ago` : `${Math.round(minutes / 60)} h ago`;
    this.textContent = `status.js written ${when}`;
    if (age > STALE_AFTER_MS) this.classList.add("border-amber-400", "text-amber-700", "dark:text-amber-400");
  }
}

class Env extends HTMLElement {
  connectedCallback() {
    const name = this.getAttribute("name");
    const site = SITES[name];
    const tpl = document.getElementById("tpl-env").content.cloneNode(true);
    tpl.querySelector("[data-name]").textContent = name;
    const rows = tpl.querySelector("[data-rows]");
    const hint = tpl.querySelector("[data-hint]");
    const s = status();
    const env = s && s.environments && s.environments[name];
    const stale = s && Date.now() - Date.parse(s.generatedAt) > STALE_AFTER_MS;
    const tunnel = tpl.querySelector("[data-tunnel]");
    tunnel.textContent = !env
      ? "no status yet"
      : env.tunnel
        ? env.nodeAnswers
          ? "tunnel up"
          : "tunnel up, node silent"
        : "tunnel down";
    if (env && env.tunnel && env.nodeAnswers && !stale) tunnel.classList.add("border-emerald-500/40", "text-emerald-700", "dark:text-emerald-400");
    else tunnel.classList.add("border-amber-400", "text-amber-700", "dark:text-amber-400");
    if (stale) tunnel.textContent += " · stale";

    rows.appendChild(row(null, "Site", link(site.url, site.host), `needs the tunnel and /etc/hosts: ${site.node}  ${site.host}`));

    if (env) {
      for (const [key, forward] of Object.entries(env.forwards)) {
        if (key === "database") {
          rows.appendChild(databaseRow(name, forward));
          continue;
        }
        const r = row(forward.url, FORWARD_LABELS[key] || key, link(forward.url, `localhost:${forward.port}`));
        if (forward.up && !forward.managed) r.querySelector("[data-value]").appendChild(el("span", "ml-2 text-xs text-muted-foreground", "not started by ej.sh"));
        rows.appendChild(r);
      }
      rows.appendChild(row(null, "Running", versionLink(env.running)));
      const same = env.running.version === env.resolvable.version;
      const resolvable = row(null, "Next", same ? el("span", "text-muted-foreground", "same — the cluster is current") : versionLink(env.resolvable));
      rows.appendChild(resolvable);
    } else {
      hint.textContent = "Nothing known about this environment yet. Run scripts/ej.sh status once; ej.sh up writes it too.";
      hint.classList.remove("hidden");
    }
    this.appendChild(tpl);
  }
}

function row(probeUrl, label, valueNode, title) {
  const tpl = document.getElementById("tpl-env-row").content.cloneNode(true);
  const dot = tpl.querySelector("ej-dot");
  if (probeUrl) dot.setAttribute("url", probeUrl);
  else dot.replaceWith(el("span", "inline-block size-2.5 shrink-0"));
  tpl.querySelector("[data-label]").textContent = label;
  const value = tpl.querySelector("[data-value]");
  value.appendChild(valueNode);
  value.title = title || valueNode.textContent;
  return tpl.firstElementChild;
}

// PostgreSQL speaks no HTTP, so the page cannot probe it. The dot is ej.sh's last pg_isready, and
// the button copies a read-only psql session (CLUSTER_ACCESS.md §7).
function databaseRow(envName, forward) {
  const command =
    `PGPASSWORD="$(kubectl --context event-junkie-${envName} get secret events-db -n event-junkie -o jsonpath='{.data.password}' | base64 -d)" ` +
    `PGOPTIONS='-c default_transaction_read_only=on' psql -h 127.0.0.1 -p ${forward.port} -U events -d events`;
  const value = el("span", "flex flex-wrap items-center gap-2");
  value.appendChild(el("code", "font-mono text-sm", `localhost:${forward.port}`));
  value.appendChild(copyButton(command));
  if (forward.up && !forward.managed) value.appendChild(el("span", "text-xs text-muted-foreground", "not started by ej.sh"));
  const r = row(null, "PostgreSQL", value, "copy: a read-only psql session");
  r.firstElementChild.className = forward.up ? DOT_UP : DOT_DOWN;
  r.firstElementChild.title = forward.up ? "answered pg_isready when status.js was written" : "no answer when status.js was written — run scripts/ej.sh up";
  return r;
}

function link(href, text) {
  const a = el("a", "font-medium text-primary underline-offset-2 hover:underline", text);
  a.href = href;
  a.target = "_blank";
  a.rel = "noopener";
  return a;
}

function versionLink(v) {
  if (!v || !v.version) return el("span", "text-muted-foreground", "unknown");
  if (v.version.startsWith("(")) return el("span", "text-muted-foreground", v.version);
  return v.link ? link(v.link, v.version) : el("span", null, v.version);
}

class Links extends HTMLElement {
  connectedCallback() {
    const data = links();
    if (!data) {
      this.textContent = "links.js is missing — run scripts/dashboard-parity.sh";
      return;
    }
    // A grid keeps the numbered sections in reading order; items-start stops a short box stretching to its row.
    this.className = "grid items-start gap-4 md:grid-cols-2 2xl:grid-cols-3";
    for (const section of data.sections) {
      const box = el("div", "min-w-0 overflow-hidden rounded-xl border bg-card shadow-sm");
      box.id = `links-${section.number}`;
      const title = el("h3", "flex items-baseline gap-2 border-b bg-muted/50 px-4 py-2.5 text-sm font-semibold");
      title.appendChild(el("span", "font-mono text-xs text-muted-foreground", String(section.number).padStart(2, "0")));
      title.appendChild(el("span", null, section.title));
      box.appendChild(title);
      const list = el("ul", "divide-y text-sm");
      for (const r of section.rows) {
        const li = el("li", "space-y-1 px-4 py-2.5");
        // Long hostnames and paths break anywhere rather than push the box wider than its column.
        const label = r.url ? link(r.url, r.label) : el("code", "font-mono text-xs", r.label);
        label.classList.add("block", "[overflow-wrap:anywhere]");
        li.appendChild(label);
        if (r.status) {
          const badge = el("span", "inline-block max-w-full rounded-md border px-1.5 py-0.5 text-[11px] leading-4 [overflow-wrap:anywhere]");
          badge.innerHTML = r.status;
          badge.classList.add(...statusTone(badge.textContent).split(" "));
          li.appendChild(badge);
        }
        const what = el("div", "text-xs leading-5 text-muted-foreground [overflow-wrap:anywhere]");
        what.innerHTML = r.what;
        li.appendChild(what);
        list.appendChild(li);
      }
      box.appendChild(list);
      this.appendChild(box);
    }
  }
}

// The status text is free prose from LINKS.md; its first word is enough to tell live from not-yet.
function statusTone(statusText) {
  const text = statusText.trim();
  if (/^(Live|In use|Concluded|Verified|Registered|Rented|Adopted|Set)/i.test(text)) return "border-emerald-500/30 bg-emerald-500/10 text-emerald-800 dark:text-emerald-300";
  if (/^(Not|Optional)/i.test(text)) return "border-amber-500/30 bg-amber-500/10 text-amber-800 dark:text-amber-300";
  return "bg-muted text-muted-foreground";
}

class Cheatsheet extends HTMLElement {
  connectedCallback() {
    const data = links();
    if (!data) return;
    this.className = "block space-y-4";
    for (const group of data.cheatsheet) {
      const box = el("div", "overflow-hidden rounded-xl border bg-card shadow-sm");
      box.appendChild(el("h3", "border-b bg-muted/50 px-4 py-2.5 text-sm font-semibold", group.heading));
      const list = el("div", "divide-y");
      for (const c of group.commands) {
        const line = el("div", "flex items-start gap-3 px-4 py-2");
        const text = el("div", "min-w-0 flex-1");
        text.appendChild(el("pre", "overflow-x-auto whitespace-pre font-mono text-xs leading-5", c.command));
        if (c.note) text.appendChild(el("div", "mt-0.5 text-xs text-muted-foreground", c.note));
        line.appendChild(text);
        line.appendChild(copyButton(c.command));
        list.appendChild(line);
      }
      box.appendChild(list);
      this.appendChild(box);
    }
  }
}

customElements.define("ej-dot", Dot);
customElements.define("ej-command", Command);
customElements.define("ej-freshness", Freshness);
customElements.define("ej-env", Env);
customElements.define("ej-links", Links);
customElements.define("ej-cheatsheet", Cheatsheet);
