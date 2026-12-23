const Puzzles = (() => {
  let app, head, stars, starsFor, go;
  const $ = (s) => app.querySelector(s);
  const esc = (s) => String(s).replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);
  const split = (s) => s.split(" = ");
  const shuffle = (a) => {
    for (let i = a.length; i > 1; ) {
      const j = Math.floor(Math.random() * i--);
      [a[i], a[j]] = [a[j], a[i]];
    }
    return a;
  };
  const plural = (n, one, many = one + "s") => `${n} ${n === 1 ? one : many}`;
  const ON = 1e3;
  const keyOf = (at) => `p-${at.game}-${at.set.id}-${LEVELS[at.level].toLowerCase()}`;
  const pieces = (level) => PUZZLES.jig.grid[level][0] * PUZZLES.jig.grid[level][1];
  const pairCount = (at) => at.set.levels[at.level].length;
  const limits = (at) => at.game === "jig" ? [Math.ceil(pieces(at.level) * 0.2), Math.ceil(pieces(at.level) * 0.5)] : [pairCount(at) * 2, Math.ceil(pairCount(at) * 2.75)];
  function starsOf(at, score) {
    if (score === void 0) return 0;
    if (at.game === "words") return starsFor(score);
    const [three, two] = limits(at), n = ON - score;
    return n <= three ? 3 : n <= two ? 2 : 1;
  }
  const say = (at, score) => at.game === "words" ? `${score} of 5` : at.game === "jig" ? plural(ON - score, "wrong place", "wrong places") : plural(ON - score, "try", "tries");
  const sum = (game, set) => LEVELS.reduce((t, _, level) => {
    const at = { game, set, level };
    return t + starsOf(at, Store.best(keyOf(at)));
  }, 0);
  const total = (game) => PUZZLES[game].sets.reduce((t, s) => t + sum(game, s), 0);
  const most = (game) => PUZZLES[game].sets.length * LEVELS.length * 3;
  const all = (f) => Object.keys(PUZZLES).reduce((t, g) => t + f(g), 0);
  let runs = {};
  try {
    runs = JSON.parse(localStorage.getItem("hp-puzzle-runs")) || {};
  } catch (e) {
  }
  const keep = () => {
    try {
      localStorage.setItem("hp-puzzle-runs", JSON.stringify(runs));
    } catch (e) {
    }
  };
  function finish(at, run, score) {
    run.score = score;
    run.before = Store.saveScore(keyOf(at), score);
    run.done = true;
    keep();
  }
  function read(name) {
    const m = /^puzzles(?:-([a-z]+)(?:-([a-z0-9]+)(?:-([a-z]+)(-result)?)?)?)?$/.exec(name);
    if (!m) return null;
    const game = PUZZLES[m[1]] && m[1], set = game && PUZZLES[game].sets.find((s) => s.id === m[2]);
    const level = set ? LEVELS.findIndex((l) => l.toLowerCase() === m[3]) : -1;
    const view = !game ? "games" : !set ? "sets" : level < 0 ? "levels" : m[4] ? "result" : "play";
    return { view, game, set, level };
  }
  const link = (...parts) => ["puzzles", ...parts].join("-");
  const linkTo = (at, level = at.level) => link(at.game, at.set.id, LEVELS[level].toLowerCase());
  function draw(name) {
    const at = read(name);
    document.querySelector("#scene").className = at.view === "play" ? "desk" : at.view === "result" ? "forest" : "library";
    document.body.dataset.view = { play: "puzzle", result: "result" }[at.view] || "puzzles";
    fit = null;
    screens[at.view](at);
  }
  const row = (href, title, note, end = "") => `<li><a href="#${href}"><span>${esc(title)}<small>${note}</small></span>${end}</a></li>`;
  const screens = {
    games() {
      app.innerHTML = head("Puzzles", "home", `${all(total)} of ${all(most)} stars`) + `<nav class="pile">${Object.entries(PUZZLES).map(([g, p], i) => `<a class="tome ${["blue", "red", "green"][i]}" href="#${link(g)}"><b>${p.title}</b><span>${p.about}<br>${total(g)} of ${most(g)} stars</span></a>`).join("")}</nav>`;
    },
    sets({ game }) {
      const p = PUZZLES[game];
      app.innerHTML = head(p.title, link(), p.about) + (game === "jig" ? `<ul class="pictures">${p.sets.map((s) => `<li><a href="#${link(game, s.id)}"><i style="background-image:url(${s.file})"></i><span>${esc(s.title)}<small>${sum(game, s)} of 15 stars</small></span></a></li>`).join("")}</ul>` : `<ul class="list">${p.sets.map((s) => row(link(game, s.id), s.title, `${sum(game, s)} of 15 stars`)).join("")}</ul>`);
    },
    levels({ game, set }) {
      const p = PUZZLES[game];
      app.innerHTML = head(esc(set.title), link(game), p.title) + `<ul class="list levels">${LEVELS.map((l, level) => {
        const at = { game, set, level }, b = Store.best(keyOf(at)), run = runs[game];
        const open = (run == null ? void 0 : run.key) === keyOf(at) && !run.done && run.begun;
        return row(linkTo(at), l, `${p.level[level]}. ${open ? "In progress" : b === void 0 ? "Not played yet" : `Best: ${say(at, b)}`}`, stars(starsOf(at, b)));
      }).join("")}</ul><p class="note">${{
        jig: "Finishing earns a star. The fewer pieces you put in a wrong place, the more stars you get.",
        pairs: "Finishing earns a star. The fewer tries you need, the more stars you get.",
        words: "5 words solved earns three stars, 4 earns two, 3 earns one."
      }[game]}</p>`;
    },
    play(at) {
      var _a;
      const key = keyOf(at);
      if (((_a = runs[at.game]) == null ? void 0 : _a.key) !== key || runs[at.game].done) {
        runs[at.game] = { key, ...games[at.game].start(at) };
        keep();
      }
      app.innerHTML = head(LEVELS[at.level], link(at.game, at.set.id), esc(at.set.title)) + `<section class="game ${at.game}"></section>`;
      games[at.game].play(at, runs[at.game], $(".game"));
    },
    result(at) {
      const run = runs[at.game];
      if ((run == null ? void 0 : run.key) !== keyOf(at) || !run.done) return go(link(at.game, at.set.id), true);
      const sets = PUZZLES[at.game].sets, after = sets[sets.indexOf(at.set) + 1];
      const next = at.level < 4 ? [linkTo(at, at.level + 1), `Next level: ${LEVELS[at.level + 1]}`] : after ? [link(at.game, after.id), `Next: ${after.title}`] : [link(), "All puzzles"];
      const best = run.before === void 0 ? "Your first result here is saved." : run.score > run.before ? `A new best. It was ${say(at, run.before)}.` : `Your best is ${say(at, run.before)}.`;
      app.innerHTML = `<header><div><p>${esc(at.set.title)}, ${LEVELS[at.level]}</p><h1 tabindex="-1">${{ jig: "Picture complete", pairs: "All pairs found", words: `${run.score} of 5 solved` }[at.game]}</h1></div></header>
        ${stars(starsOf(at, run.score))}<p class="best">${at.game === "words" ? "" : `Finished with ${say(at, run.score)}. `}${best}</p>
        <div class="acts"><button class="main" id="next">${esc(next[1])}</button><button id="again">Play again</button><button id="levels">All levels</button></div>${games[at.game].recap(at, run)}`;
      $("#next").onclick = () => go(next[0], true);
      $("#again").onclick = () => go(linkTo(at), true);
      $("#levels").onclick = () => go(link(at.game, at.set.id), true);
    }
  };
  let fit = null;
  addEventListener("resize", () => fit == null ? void 0 : fit());
  const games = {};
  const TAB = [[0.28, 0.02, 0.45, 0.05, 0.44, -0.04], [0.43, -0.08, 0.37, -0.09, 0.37, -0.15], [0.37, -0.25, 0.63, -0.25, 0.63, -0.15], [0.63, -0.09, 0.57, -0.08, 0.56, -0.04], [0.55, 0.05, 0.72, 0.02, 1, 0]];
  const RIM = 0.27;
  const WIDE = 960;
  function dice(text) {
    let s = 7;
    for (const c of text) s = Math.imul(s ^ c.charCodeAt(0), 16777619) >>> 0;
    return () => {
      s = Math.imul(s, 1664525) + 1013904223 >>> 0;
      return s / 4294967296;
    };
  }
  function cut(key, cols, rows, w, h) {
    const rnd = dice(key), small = Math.min(w, h);
    const side = (x0, y0, x1, y1, flat) => {
      if (flat) return { from: [x0, y0], to: [x1, y1], curves: null };
      const up = rnd() < 0.5 ? 1 : -1, slip = (rnd() - 0.5) * 0.12, dx = x1 - x0, dy = y1 - y0, len = Math.hypot(dx, dy);
      const at = (t, n) => {
        const u = t > 0 && t < 1 ? t + slip : t;
        return [x0 + dx * u - dy / len * n * small * up, y0 + dy * u + dx / len * n * small * up];
      };
      return { from: [x0, y0], to: [x1, y1], curves: TAB.map((c) => [at(c[0], c[1]), at(c[2], c[3]), at(c[4], c[5])]) };
    };
    const across = [], down = [];
    for (let r = 0; r <= rows; r++) across.push(Array.from({ length: cols }, (_, c) => side(c * w, r * h, (c + 1) * w, r * h, r === 0 || r === rows)));
    for (let r = 0; r < rows; r++) down.push(Array.from({ length: cols + 1 }, (_, c) => side(c * w, r * h, c * w, (r + 1) * h, c === 0 || c === cols)));
    const walk = (p, s, back) => {
      if (!s.curves) return p.lineTo(...back ? s.from : s.to);
      if (!back) for (const c of s.curves) p.bezierCurveTo(...c[0], ...c[1], ...c[2]);
      else for (let i = s.curves.length - 1; i >= 0; i--) p.bezierCurveTo(...s.curves[i][1], ...s.curves[i][0], ...i ? s.curves[i - 1][2] : s.from);
    };
    return (n) => {
      const c = n % cols, r = Math.floor(n / cols), p = new Path2D();
      p.moveTo(c * w, r * h);
      walk(p, across[r][c]);
      walk(p, down[r][c + 1]);
      walk(p, across[r + 1][c], true);
      walk(p, down[r][c], true);
      p.closePath();
      return p;
    };
  }
  const photo = (file) => new Promise((ok, no) => {
    const i = new Image();
    i.onload = () => ok(i);
    i.onerror = no;
    i.src = file;
  });
  games.jig = {
    start: (at) => ({ tray: shuffle(Array.from({ length: pieces(at.level) }, (_, i) => i)), misses: 0 }),
    async play(at, run, box) {
      const [cols, rows] = PUZZLES.jig.grid[at.level], count = cols * rows;
      box.innerHTML = `<p class="bar"><span id="left" role="status"></span><button id="peek" aria-pressed="false">See the picture</button></p>
        <div class="board" tabindex="0" role="application" aria-label="Jigsaw board. Choose a piece below, then use the arrow keys and Enter to place it."><canvas></canvas><i class="cell" hidden></i></div>
        <div class="tray" aria-label="Loose pieces"></div>`;
      const board = $(".board"), tray = $(".tray"), cell = $(".cell"), left = $("#left"), ground = board.querySelector("canvas");
      let img;
      try {
        img = await photo(at.set.file);
      } catch (e) {
        if (box.isConnected) box.innerHTML = `<p class="note">The picture did not load. Please go back and try again.</p>`;
        return;
      }
      if (!box.isConnected) return;
      const W = WIDE, H = WIDE * 1.25, w = W / cols, h = H / rows, rim = Math.min(w, h) * RIM, shape = cut(run.key, cols, rows, w, h);
      const lit = document.createElement("canvas");
      lit.width = W;
      lit.height = H;
      const l0 = lit.getContext("2d");
      l0.filter = `brightness(${at.set.light || 1})`;
      l0.drawImage(img, 0, img.naturalHeight * at.set.top, img.naturalWidth, img.naturalWidth * 1.25, 0, 0, W, H);
      const paint = (g) => g.drawImage(lit, 0, 0);
      ground.width = W;
      ground.height = H;
      const g0 = ground.getContext("2d");
      if (at.level < 2) {
        g0.globalAlpha = 0.26;
        paint(g0);
        g0.globalAlpha = 1;
      }
      if (at.level < 1) {
        g0.strokeStyle = "#f3e9d640";
        g0.lineWidth = 2;
        for (let n = 0; n < count; n++) g0.stroke(shape(n));
      }
      const piece = (n) => {
        const c = document.createElement("canvas"), g = c.getContext("2d"), p = shape(n);
        c.width = Math.ceil(w + rim * 2);
        c.height = Math.ceil(h + rim * 2);
        g.translate(rim - n % cols * w, rim - Math.floor(n / cols) * h);
        g.save();
        g.shadowColor = "#000c";
        g.shadowBlur = 9;
        g.shadowOffsetY = 4;
        g.fillStyle = "#3a2a1c";
        g.fill(p);
        g.restore();
        g.save();
        g.clip(p);
        paint(g);
        g.lineWidth = 5;
        g.translate(1.6, 2.2);
        g.strokeStyle = "#fff6";
        g.stroke(p);
        g.translate(-3.2, -4.4);
        g.strokeStyle = "#0009";
        g.stroke(p);
        g.restore();
        return c;
      };
      const place = (n) => {
        const c = piece(n);
        c.className = "set";
        c.dataset.n = n;
        c.style.cssText = `left:${(n % cols * w - rim) / W * 100}%;top:${(Math.floor(n / cols) * h - rim) / H * 100}%;width:${c.width / W * 100}%`;
        board.append(c);
      };
      const loose = new Set(run.tray);
      for (let n = 0; n < count; n++) if (!loose.has(n)) place(n);
      for (const n of run.tray) {
        const b = document.createElement("button");
        b.className = "piece";
        b.dataset.n = n;
        b.setAttribute("aria-pressed", "false");
        b.setAttribute("aria-label", `Loose piece ${tray.children.length + 1}`);
        b.append(piece(n));
        tray.append(b);
      }
      let chosen = null, spot = [0, 0], done = false;
      const tell = () => {
        left.textContent = done ? "Finished" : `${plural(run.tray.length, "piece")} left${run.misses ? `, ${plural(run.misses, "wrong place", "wrong places")}` : ""}`;
      };
      const choose = (b) => {
        chosen == null ? void 0 : chosen.setAttribute("aria-pressed", "false");
        chosen = b === chosen ? null : b;
        chosen == null ? void 0 : chosen.setAttribute("aria-pressed", "true");
        board.classList.toggle("ready", !!chosen);
        if (!chosen) cell.hidden = true;
      };
      function drop(b, x, y, onBoard = true) {
        const n = +b.dataset.n, right = Math.hypot(x - (n % cols + 0.5), y - (Math.floor(n / cols) + 0.5)) < 0.62;
        if (!right && (!onBoard || x < 0 || y < 0 || x > cols || y > rows)) return;
        if (chosen) choose(chosen);
        run.begun = true;
        if (!right) {
          run.misses++;
          keep();
          tell();
          b.classList.remove("wrong");
          void b.offsetWidth;
          b.classList.add("wrong");
          return;
        }
        run.tray = run.tray.filter((k) => k !== n);
        keep();
        b.remove();
        place(n);
        if (!run.tray.length) end();
        tell();
      }
      function end() {
        done = true;
        finish(at, run, Math.max(0, ON - run.misses));
        peek(false);
        $("#peek").hidden = true;
        board.classList.add("whole");
        tray.outerHTML = `<button class="main" id="on">See your result</button>`;
        $("#on").onclick = () => go(linkTo(at) + "-result", true);
        $("#on").focus({ preventScroll: true });
      }
      const peek = (on) => {
        board.classList.toggle("peek", on);
        $("#peek").setAttribute("aria-pressed", on);
        $("#peek").textContent = on ? "Hide the picture" : "See the picture";
      };
      const whole = document.createElement("canvas");
      whole.className = "photo";
      whole.width = W;
      whole.height = H;
      paint(whole.getContext("2d"));
      board.append(whole);
      $("#peek").onclick = () => peek(!board.classList.contains("peek"));
      let held = null, dragged = false;
      tray.onpointerdown = (e) => {
        const b = e.target.closest(".piece");
        if (!b || held || e.button) return;
        held = { b, id: e.pointerId, x: e.clientX, y: e.clientY, ghost: null, touch: e.pointerType !== "mouse" };
        dragged = false;
      };
      const where = (e) => {
        const r = board.getBoundingClientRect(), up = held.touch ? r.height / rows * 0.55 : 0;
        return { r, x: e.clientX, y: e.clientY - up };
      };
      tray.onpointermove = (e) => {
        if (!held || e.pointerId !== held.id) return;
        if (!held.ghost) {
          const dx = Math.abs(e.clientX - held.x), dy = Math.abs(e.clientY - held.y);
          if (Math.hypot(dx, dy) < 7) return;
          if (held.touch && (tray.scrollWidth > tray.clientWidth && dx > dy || tray.scrollHeight > tray.clientHeight && dy > dx)) {
            held = null;
            return;
          }
          tray.setPointerCapture(e.pointerId);
          peek(false);
          dragged = true;
          const c = held.b.firstChild.cloneNode();
          c.getContext("2d").drawImage(held.b.firstChild, 0, 0);
          c.className = "ghost";
          c.style.width = `${c.width / W * board.clientWidth}px`;
          document.body.append(c);
          held.ghost = c;
          held.b.classList.add("away");
        }
        const p = where(e);
        held.ghost.style.transform = `translate(${p.x}px,${p.y}px) translate(-50%,-50%)`;
      };
      const release = (e) => {
        if (!held || e.pointerId !== held.id) return;
        const h0 = held;
        if (h0.ghost) {
          const p = where(e);
          h0.ghost.remove();
          h0.b.classList.remove("away");
          held = null;
          if (e.type === "pointerup") drop(h0.b, (p.x - p.r.left) / p.r.width * cols, (p.y - p.r.top) / p.r.height * rows, e.clientY < p.r.bottom);
        }
        held = null;
      };
      tray.onpointerup = tray.onpointercancel = release;
      tray.onclick = (e) => {
        const b = e.target.closest(".piece");
        if (dragged) {
          dragged = false;
          return;
        }
        if (b) {
          peek(false);
          choose(b);
        }
      };
      board.onclick = (e) => {
        if (!chosen) return;
        const r = board.getBoundingClientRect();
        drop(chosen, Math.floor((e.clientX - r.left) / r.width * cols) + 0.5, Math.floor((e.clientY - r.top) / r.height * rows) + 0.5);
      };
      board.onkeydown = (e) => {
        const step = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] }[e.key];
        if (!chosen || !step && e.key !== "Enter") return;
        e.preventDefault();
        if (!step) return drop(chosen, spot[0] + 0.5, spot[1] + 0.5);
        spot = [Math.min(cols - 1, Math.max(0, spot[0] + step[0])), Math.min(rows - 1, Math.max(0, spot[1] + step[1]))];
        cell.hidden = false;
        cell.style.cssText = `left:${spot[0] / cols * 100}%;top:${spot[1] / rows * 100}%;width:${100 / cols}%;height:${100 / rows}%`;
      };
      fit = () => {
        if (!box.isConnected) return;
        const beside = getComputedStyle(box).flexDirection === "row";
        const roomW = box.clientWidth - (beside ? 150 : 0), size = Math.min(88, Math.max(54, roomW / cols));
        box.style.setProperty("--piece", `${size}px`);
        const used = beside ? 0 : [...box.children].reduce((t, el) => t + (el === board ? 0 : el.offsetHeight), 0) + 20;
        const wide = Math.max(150, Math.min(roomW, (box.clientHeight - used) / 1.25));
        board.style.width = `${Math.floor(wide)}px`;
        board.style.height = `${Math.floor(wide * 1.25)}px`;
      };
      fit();
      tell();
      if (!run.tray.length) end();
    },
    recap: (at) => `<div class="finished" role="img" aria-label="The finished picture: ${esc(at.set.title)}" style="background-image:url(${at.set.file})"></div>`
  };
  games.pairs = {
    start: (at) => ({ deck: shuffle(at.set.levels[at.level].flatMap((_, i) => [[i, 0], [i, 1]])), found: [], open: [], tries: 0 }),
    play(at, run, box) {
      const list = at.set.levels[at.level].map(split), hinted = at.level < 3, cards = run.deck.length;
      box.innerHTML = `<p class="bar"><span id="left" role="status"></span></p>
        <div class="cards" style="--c:${cards === 8 ? 2 : 3};--cw:${cards === 18 ? 6 : 4}">${run.deck.map(([i, side], k) => `<button class="card" data-k="${k}"><span class="back-face ${hinted && side ? "alt" : ""}"></span><span class="face ${side ? "" : "name"}">${esc(list[i][side])}</span></button>`).join("")}</div><div class="end"></div>`;
      const all2 = [...box.querySelectorAll(".card")], left = $("#left");
      const tell = (note = "") => {
        left.textContent = `${note}${run.found.length} of ${list.length} pairs, ${plural(run.tries, "try", "tries")}. Three stars: up to ${limits(at)[0]}.`;
      };
      const show = () => all2.forEach((b, k) => {
        const [i, side] = run.deck[k], got = run.found.includes(i), up = got || run.open.includes(k);
        b.classList.toggle("up", up);
        b.classList.toggle("got", got);
        b.classList.toggle("off", !got && run.open.length === 2 && run.open.includes(k));
        b.setAttribute("aria-label", up ? `${list[i][side]}${got ? ", pair found" : ""}` : `Card ${k + 1}, face down${hinted ? side ? ", green" : ", red" : ""}`);
      });
      const end = () => {
        $(".end").innerHTML = `<button class="main" id="on">See your result</button>`;
        $("#on").onclick = () => go(linkTo(at) + "-result", true);
        $("#on").focus({ preventScroll: true });
      };
      $(".cards").onclick = (e) => {
        const b = e.target.closest(".card");
        if (run.done) return;
        if (run.open.length === 2) run.open = [];
        const k = b ? +b.dataset.k : -1;
        if (b && !run.open.includes(k) && !run.found.includes(run.deck[k][0])) {
          run.open.push(k);
          run.begun = true;
        }
        let note = "";
        if (run.open.length === 2) {
          run.tries++;
          const [a, c] = run.open.map((o) => run.deck[o][0]);
          if (a === c) {
            run.found.push(a);
            run.open = [];
            note = "A pair! ";
          } else note = "Not a pair. ";
        }
        keep();
        show();
        tell(note);
        if (run.found.length === list.length) {
          finish(at, run, Math.max(0, ON - run.tries));
          end();
        }
      };
      show();
      tell();
    },
    recap: (at) => `<h2>The pairs</h2><ol class="answers">${at.set.levels[at.level].map(split).map(([a, b]) => `<li><p>${esc(a)}</p><p>${esc(b)}</p></li>`).join("")}</ol>`
  };
  const letters = (answer) => answer.toUpperCase().replace(/[^A-Z]/g, "");
  const hintsFor = (answer) => letters(answer).length > 8 ? 2 : 1;
  function mix(answer) {
    const word = letters(answer);
    let out;
    do
      out = shuffle([...word]).join("");
    while (out === word);
    return { tiles: out, slots: Array(word.length).fill(-1), fixed: 0, hints: hintsFor(answer) };
  }
  games.words = {
    start: (at) => ({ at: 0, got: [], ...mix(split(at.set.levels[at.level][0])[0]) }),
    play(at, run, box) {
      const list = at.set.levels[at.level].map(split);
      const turn = (note = "") => {
        const i = run.at, [answer, clue] = list[i], word = letters(answer), over = run.got[i] !== void 0;
        const used = new Set(run.slots);
        let k = 0;
        box.innerHTML = `<div class="sheet">
          <p class="count">Word ${i + 1} of 5<span aria-hidden="true">${list.map((_, n) => `<i class="${run.got[n] === void 0 ? n === i ? "now" : "" : run.got[n] ? "ok" : "no"}"></i>`).join("")}</span></p>
          <h2 id="q" tabindex="-1">${esc(clue)}</h2>
          <div class="slots ${over ? run.got[i] ? "ok" : "no" : note ? "wrong" : ""}" role="group" aria-label="Your word">${answer.split(/[ -]/).map((part) => `<span style="--n:${letters(part).length}">${[...letters(part)].map(() => {
          const n = k++, t = run.slots[n], c = over ? word[n] : t < 0 ? "" : run.tiles[t];
          return `<button data-slot="${n}" ${over || t < 0 || n < run.fixed ? "disabled" : ""} class="${n < run.fixed ? "fixed" : ""}" aria-label="${c ? `${c}, take back` : "Empty"}">${c}</button>`;
        }).join("")}</span>`).join("")}</div>
          <p role="status" class="say">${over ? run.got[i] ? "<b>Correct.</b>" : `The answer is <b>${esc(answer)}</b>.` : note}</p>
          ${over ? `<button class="main" id="on">${i < 4 ? "Next word" : "See your result"}</button>` : `
          <div class="tiles" role="group" aria-label="Letters">${[...run.tiles].map((c, n) => `<button data-tile="${n}" ${used.has(n) ? "disabled" : ""} aria-label="${c}">${c}</button>`).join("")}</div>
          <div class="tools"><button id="clear">Clear</button><button id="hint" ${run.hints ? "" : "disabled"}>${run.hints ? `Hint (${run.hints})` : "No hints left"}</button><button id="give">Show answer</button></div>`}
        </div>`;
        const settle = (right) => {
          run.got[i] = right;
          keep();
          turn();
          $("#on").focus({ preventScroll: true });
          $("#on").scrollIntoView({ block: "nearest" });
        };
        const check = () => {
          run.begun = true;
          if (run.slots.includes(-1)) {
            keep();
            return turn();
          }
          if (run.slots.map((t) => run.tiles[t]).join("") === word) return settle(true);
          keep();
          turn("Not quite. Tap a letter in your word to take it back.");
        };
        const add = (t) => {
          const n = run.slots.indexOf(-1);
          if (n >= 0) {
            run.slots[n] = t;
            check();
          }
        };
        for (const b of box.querySelectorAll("[data-tile]")) b.onclick = () => add(+b.dataset.tile);
        for (const b of box.querySelectorAll("[data-slot]")) b.onclick = () => {
          run.slots[+b.dataset.slot] = -1;
          keep();
          turn();
        };
        box.onkeydown = null;
        type = over ? null : (e) => {
          if (e.key === "Backspace") {
            let n = run.slots.length - 1;
            while (n >= run.fixed && run.slots[n] < 0) n--;
            if (n >= run.fixed) {
              run.slots[n] = -1;
              keep();
              turn();
            }
          } else if (/^[a-z]$/i.test(e.key)) {
            const t = [...run.tiles].findIndex((c, n) => c === e.key.toUpperCase() && !run.slots.includes(n));
            if (t >= 0) add(t);
          }
        };
        if (over) {
          $("#on").onclick = () => {
            if (i < 4) {
              Object.assign(run, { at: i + 1 }, mix(list[i + 1][0]));
              keep();
              turn();
              scrollTo(0, 0);
              $("#q").focus({ preventScroll: true });
              return;
            }
            finish(at, run, run.got.filter(Boolean).length);
            go(linkTo(at) + "-result", true);
          };
          return;
        }
        $("#clear").onclick = () => {
          run.slots = run.slots.map((t, n) => n < run.fixed ? t : -1);
          keep();
          turn();
        };
        $("#give").onclick = () => {
          run.begun = true;
          settle(false);
        };
        $("#hint").onclick = () => {
          let n = run.fixed;
          while (n < word.length && run.slots[n] >= 0 && run.tiles[run.slots[n]] === word[n]) n++;
          if (n === word.length) return;
          const free = [...run.tiles].findIndex((c, t) => c === word[n] && !run.slots.includes(t));
          const from = free < 0 ? run.slots.findIndex((t, s) => s > n && run.tiles[t] === word[n]) : -1;
          const tile = free < 0 ? run.slots[from] : free;
          if (from >= 0) run.slots[from] = -1;
          run.slots[n] = tile;
          run.fixed = n + 1;
          run.hints--;
          check();
        };
      };
      turn();
    },
    recap: (at, run) => `<h2>Your words</h2><ol class="answers">${at.set.levels[at.level].map(split).map(([a, c], i) => `<li class="${run.got[i] ? "ok" : "no"}"><p>${esc(a)}</p><p><b>${run.got[i] ? "Solved" : "Missed"}:</b> ${esc(c)}</p></li>`).join("")}</ol>`
  };
  let type = null;
  addEventListener("keydown", (e) => {
    if (type && app.querySelector(".words") && !e.ctrlKey && !e.metaKey && !e.altKey) type(e);
  });
  return {
    use(helpers) {
      ({ app, head, stars, starsFor, go } = helpers);
    },
    has: (name) => !!read(name),
    playing: (name) => {
      var _a;
      return ["play", "result"].includes((_a = read(name)) == null ? void 0 : _a.view);
    },
    draw,
    total: () => all(total),
    most: () => all(most)
  };
})();
