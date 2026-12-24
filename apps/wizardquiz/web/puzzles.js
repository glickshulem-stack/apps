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
  const pairCount = (at) => at.set.levels[at.level].length;
  const limits = (at) => [pairCount(at) * 2, Math.ceil(pairCount(at) * 2.75)];
  function starsOf(at, score) {
    if (score === void 0) return 0;
    if (at.game === "words") return starsFor(score);
    const [three, two] = limits(at), n = ON - score;
    return n <= three ? 3 : n <= two ? 2 : 1;
  }
  const say = (at, score) => at.game === "words" ? `${score} of 5` : plural(ON - score, "try", "tries");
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
    screens[at.view](at);
  }
  const row = (href, title, note, end = "") => `<li><a href="#${href}"><span>${esc(title)}<small>${note}</small></span>${end}</a></li>`;
  const screens = {
    games() {
      app.innerHTML = head("Puzzles", "home", `${all(total)} of ${all(most)} stars`) + `<nav class="pile">${Object.entries(PUZZLES).map(([g, p], i) => `<a class="tome ${["red", "green"][i]}" href="#${link(g)}"><b>${p.title}</b><span>${p.about}<br>${total(g)} of ${most(g)} stars</span></a>`).join("")}</nav>`;
    },
    sets({ game }) {
      const p = PUZZLES[game];
      app.innerHTML = head(p.title, link(), p.about) + `<ul class="list">${p.sets.map((s) => row(link(game, s.id), s.title, `${sum(game, s)} of 15 stars`)).join("")}</ul>`;
    },
    levels({ game, set }) {
      const p = PUZZLES[game];
      app.innerHTML = head(esc(set.title), link(game), p.title) + `<ul class="list levels">${LEVELS.map((l, level) => {
        const at = { game, set, level }, b = Store.best(keyOf(at)), run = runs[game];
        const open = (run == null ? void 0 : run.key) === keyOf(at) && !run.done && run.begun;
        return row(linkTo(at), l, `${p.level[level]}. ${open ? "In progress" : b === void 0 ? "Not played yet" : `Best: ${say(at, b)}`}`, stars(starsOf(at, b)));
      }).join("")}</ul><p class="note">${{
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
      app.innerHTML = `<header><div><p>${esc(at.set.title)}, ${LEVELS[at.level]}</p><h1 tabindex="-1">${{ pairs: "All pairs found", words: `${run.score} of 5 solved` }[at.game]}</h1></div></header>
        ${stars(starsOf(at, run.score))}<p class="best">${at.game === "words" ? "" : `Finished with ${say(at, run.score)}. `}${best}</p>
        <div class="acts"><button class="main" id="next">${esc(next[1])}</button><button id="again">Play again</button><button id="levels">All levels</button></div>${games[at.game].recap(at, run)}`;
      $("#next").onclick = () => go(next[0], true);
      $("#again").onclick = () => go(linkTo(at), true);
      $("#levels").onclick = () => go(link(at.game, at.set.id), true);
    }
  };
  const games = {};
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
