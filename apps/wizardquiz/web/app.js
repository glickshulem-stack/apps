{
  let load2 = function(it) {
    var _a, _b;
    return (_b = loaded[_a = it.id]) != null ? _b : loaded[_a] = fetch(it.file).then((r) => {
      if (!r.ok) throw 0;
      return r.json();
    }).catch((e) => {
      delete loaded[it.id];
      throw e;
    });
  }, go2 = function(name, replace) {
    if (location.hash.slice(1) !== name) {
      try {
        replace ? location.replace("#" + name) : location.hash = name;
      } catch (e) {
      }
    }
    show2(name);
  }, show2 = function(name) {
    var _a;
    const moved = name !== here;
    here = name;
    draw2();
    if (moved) {
      scrollTo(0, 0);
      (_a = app.querySelector("h1")) == null ? void 0 : _a.focus({ preventScroll: true });
    }
  }, read2 = function(name) {
    if (Puzzles.has(name)) return { view: "puzzles" };
    if (name === "books" || name === "movies" || name === "reports") return { view: name };
    const m = /^([bm]\d)(?:-c(\d\d)(?:-([a-z]+)(-result)?)?)?$/.exec(name);
    const it = m && items.find((x) => x.id === m[1] && x.file);
    if (!it) return { view: "home" };
    if (!m[2]) return { view: "item", it };
    const part = +m[2], level = LEVELS.findIndex((l) => l.toLowerCase() === m[3]);
    if (!it.parts[part - 1]) return { view: "item", it };
    if (level < 0) return { view: "part", it, part };
    return { view: m[4] ? "result" : "quiz", it, part, level, key: keyOf(it.id, part, level) };
  }, draw2 = function() {
    const at = read2(here);
    if (at.view === "puzzles") return Puzzles.draw(here);
    $("#scene").className = at.view === "quiz" ? "desk" : at.view === "result" ? "forest" : "library";
    document.body.dataset.view = at.view;
    views[at.view](at);
  }, question2 = function(at, set) {
    const i = run.at, q = set[i], pick = run.picks[i], answered = pick !== void 0, ok = pick === q.answer;
    const chapter = `${at.it.id}-c${String(at.part).padStart(2, "0")}`;
    app.innerHTML = head(`${LEVELS[at.level]}`, chapter, esc(at.it.parts[at.part - 1])) + `
    <section class="sheet">
      <p class="count">Question ${i + 1} of 5<span aria-hidden="true">${set.map((s, k) => `<i class="${run.picks[k] === void 0 ? k === i ? "now" : "" : run.picks[k] === s.answer ? "ok" : "no"}"></i>`).join("")}</span></p>
      <h2 id="q" tabindex="-1">${esc(q.question)}</h2>
      <div class="choices" role="group" aria-labelledby="q">${q.choices.map((c, k) => {
      const state = !answered ? "" : k === q.answer ? "ok" : k === pick ? "no" : "rest";
      return `<button data-k="${k}" class="${state}" ${answered ? "disabled" : ""}><span>${esc(c)}</span>${state === "ok" ? "<em>Right answer</em>" : state === "no" ? "<em>Your choice</em>" : ""}</button>`;
    }).join("")}</div>
      <div role="status" class="verdict">${answered ? ok ? "<p><b>Correct.</b></p>" : `<p><b>Not this time.</b> ${esc(q.why)}</p>` : ""}</div>
      ${answered ? `<button class="main" id="on">${i < 4 ? "Next question" : "See your result"}</button>` : ""}
      <button class="link" data-report="${esc(q.id)}">${Store.reports()[q.id] ? "Reported" : "Report this question"}</button>
    </section>`;
    for (const b of app.querySelectorAll(".choices button")) b.onclick = () => {
      if (run.picks[i] !== void 0) return;
      run.picks[i] = +b.dataset.k;
      keepRun();
      question2(at, set);
      $("#on").focus({ preventScroll: true });
      $("#on").scrollIntoView({ block: "nearest", behavior: matchMedia("(prefers-reduced-motion: reduce)").matches ? "auto" : "smooth" });
    };
    if (answered) $("#on").onclick = () => {
      if (i < 4) {
        run.at++;
        keepRun();
        question2(at, set);
        scrollTo(0, 0);
        $("#q").focus({ preventScroll: true });
        return;
      }
      run.right = set.filter((s, k) => run.picks[k] === s.answer).length;
      run.before = Store.saveScore(at.key, run.right);
      run.done = true;
      keepRun();
      go2(at.key + "-result", true);
    };
    bindReports2(set, at);
  }, bindReports2 = function(set, at) {
    for (const b of app.querySelectorAll("[data-report]")) b.onclick = () => {
      const q = set.find((x) => x.id === b.dataset.report), old = Store.reports()[q.id];
      reporting = { q, at, b };
      $("#report-question").textContent = q.question;
      for (const r of document.getElementsByName("reason")) r.checked = old ? r.value === old.reason : r.id === "r-answer";
      $("#report-note").value = (old == null ? void 0 : old.note) || "";
      $("#report").showModal();
    };
  }, toast2 = function(t) {
    const el = $("#toast");
    el.textContent = t;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => el.textContent = "", 3e3);
  };
  var load = load2, go = go2, show = show2, read = read2, draw = draw2, question = question2, bindReports = bindReports2, toast = toast2;
  const $ = (s) => document.querySelector(s), app = $("#app");
  const esc = (s) => String(s).replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);
  const items = Object.entries(SHELVES).flatMap(([shelf, s]) => s.items.map((it, i) => ({ ...it, shelf, n: i + 1 })));
  const starsFor = (right) => right >= 5 ? 3 : right === 4 ? 2 : right === 3 ? 1 : 0;
  const keyOf = (id, part, level) => `${id}-c${String(part).padStart(2, "0")}-${LEVELS[level].toLowerCase()}`;
  const STAR = "M12 1.6l3.1 6.6 7.2.9-5.3 5 1.4 7.1L12 17.7l-6.4 3.5L7 14.1 1.7 9.1l7.2-.9z";
  const stars = (n, of = 3) => `<span class="stars" role="img" aria-label="${n} of ${of} stars">${Array.from({ length: of }, (_, i) => `<svg viewBox="0 0 24 24" class="${i < n ? "lit" : ""}"><path d="${STAR}"/></svg>`).join("")}</span>`;
  const ready = (shelf) => {
    const on = items.filter((i) => i.shelf === shelf && i.file), of = SHELVES[shelf].items.length, one = shelf === "books" ? "Book" : "Movie";
    return on.length === of ? `All ${of} ${shelf}` : !on.length ? "Not ready yet" : on.length === 1 ? `${one} ${on[0].n} is ready to play` : `${on.length} of ${of} ready to play`;
  };
  const sum = (id, part) => LEVELS.reduce((t, _, l) => {
    var _a;
    return t + starsFor((_a = Store.best(keyOf(id, part, l))) != null ? _a : 0);
  }, 0);
  const total = (it) => (it.parts || []).reduce((t, _, i) => t + sum(it.id, i + 1), 0);
  const loaded = {};
  let run = null;
  try {
    run = JSON.parse(localStorage.getItem("hp-quiz-run"));
  } catch (e) {
  }
  const keepRun = () => {
    try {
      localStorage.setItem("hp-quiz-run", JSON.stringify(run));
    } catch (e) {
    }
  };
  let here = "";
  const head = (title, back, note = "") => `<header>${back ? `<a class="back" href="#${back}" aria-label="Back"><svg viewBox="0 0 24 24"><path d="M15 4l-8 8 8 8"/></svg></a>` : ""}<div><h1 tabindex="-1">${title}</h1>${note ? `<p>${note}</p>` : ""}</div></header>`;
  const views = {
    home() {
      const n = Object.keys(Store.reports()).length;
      const all = items.reduce((t, it) => t + total(it), 0);
      app.innerHTML = `${head("Wizard Quiz", "", "Five questions, five levels, every chapter")}
      <nav class="pile">
        <a class="tome red" href="#books"><b>Books</b><span>${ready("books")}</span></a>
        <a class="tome green" href="#movies"><b>Movies</b><span>${ready("movies")}</span></a>
        <a class="tome blue" href="#puzzles"><b>Puzzles</b><span>${Puzzles.total()} of ${Puzzles.most()} stars</span></a>
      </nav>
      <footer>
        <p class="tally">${stars(1, 1)} ${all} of ${items.reduce((t, it) => {
        var _a;
        return t + (((_a = it.parts) == null ? void 0 : _a.length) || 0) * 15;
      }, 0)} stars</p>
        <p>${{ on: "Your scores are saved to your account.", off: "Your scores are saved on this device only.", phone: "Your scores are saved on this device." }[Store.cloud]}</p>
        <p><a href="#reports">Reported questions (${n})</a></p>
        <p>Version ${VERSION}. A fan-made quiz with original artwork.</p>
        
      </footer>`;
    },
    shelf(name) {
      const s = SHELVES[name], one = name === "books" ? "Book" : "Movie";
      app.innerHTML = head(s.name, "home") + `<ul class="list">${items.filter((i) => i.shelf === name).map((it) => it.file ? `<li><a href="#${it.id}"><i>${it.n}</i><span>${esc(it.title)}<small>${total(it)} of ${it.parts.length * 15} stars</small></span></a></li>` : `<li class="shut"><i>${it.n}</i><span>${esc(it.title)}<small>${one} ${it.n} is not ready yet</small></span></li>`).join("")}</ul>`;
    },
    books() {
      views.shelf("books");
    },
    movies() {
      views.shelf("movies");
    },
    item({ it }) {
      load2(it).catch(() => {
      });
      app.innerHTML = head(esc(it.title), it.shelf, `${total(it)} of ${it.parts.length * 15} stars`) + `<ul class="list">${it.parts.map((t, i) => {
        const n = sum(it.id, i + 1);
        return `<li><a href="#${it.id}-c${String(i + 1).padStart(2, "0")}"><i>${i + 1}</i><span>${esc(t)}<small>${n ? `${n} of 15 stars` : "No stars yet"}</small></span></a></li>`;
      }).join("")}</ul>`;
    },
    part({ it, part }) {
      load2(it).catch(() => {
      });
      app.innerHTML = head(esc(it.parts[part - 1]), it.id, `${SHELVES[it.shelf].part} ${part}`) + `<ul class="list levels">${LEVELS.map((l, i) => {
        const key = keyOf(it.id, part, i), b = Store.best(key), open = (run == null ? void 0 : run.key) === key && !run.done && run.picks.length;
        return `<li><a href="#${key}"><span>${l}<small>${open ? `In progress, question ${Math.min(run.picks.length + 1, 5)}` : b === void 0 ? "Not played yet" : `Best: ${b} of 5`}</small></span>${stars(starsFor(b != null ? b : 0))}</a></li>`;
      }).join("")}</ul><p class="note">5 right earns three stars, 4 earns two, 3 earns one.</p>`;
    },
    async quiz(at) {
      const mine = here;
      let all;
      app.innerHTML = head(LEVELS[at.level], `${at.it.id}-c${String(at.part).padStart(2, "0")}`) + `<section class="sheet"><p role="status">Opening the questions…</p></section>`;
      try {
        all = await load2(at.it);
      } catch (e) {
        if (here !== mine) return;
        app.querySelector(".sheet").innerHTML = `<h2>The questions did not load</h2><p>Check your internet connection, then try again.</p><button class="main" id="retry">Try again</button>`;
        $("#retry").onclick = draw2;
        return;
      }
      if (here !== mine) return;
      const set = all.filter((q) => q.chapter === at.part && q.level === LEVELS[at.level]);
      if ((run == null ? void 0 : run.key) !== at.key || run.done) {
        run = { key: at.key, at: 0, picks: [], done: false };
        keepRun();
      }
      question2(at, set);
    },
    async result(at) {
      if ((run == null ? void 0 : run.key) !== at.key || !run.done) return go2(`${at.it.id}-c${String(at.part).padStart(2, "0")}`, true);
      const mine = here;
      let all;
      try {
        all = await load2(at.it);
      } catch (e) {
        all = [];
      }
      if (here !== mine) return;
      const set = all.filter((q) => q.chapter === at.part && q.level === LEVELS[at.level]);
      const right = run.right, n = starsFor(right), chapter = `${at.it.id}-c${String(at.part).padStart(2, "0")}`;
      const next = at.level < 4 ? [keyOf(at.it.id, at.part, at.level + 1), `Next level: ${LEVELS[at.level + 1]}`] : at.part < at.it.parts.length ? [`${at.it.id}-c${String(at.part + 1).padStart(2, "0")}`, `Next: ${SHELVES[at.it.shelf].part} ${at.part + 1}`] : [at.it.id, "All chapters"];
      const best = run.before === void 0 ? "Your first result here is saved." : right > run.before ? `A new best. It was ${run.before} of 5.` : `Your best is ${Math.max(run.before, right)} of 5.`;
      app.innerHTML = `<header><div><p>${esc(at.it.parts[at.part - 1])}, ${LEVELS[at.level]}</p><h1 tabindex="-1">${right} of 5 right</h1></div></header>
      ${stars(n)}<p class="best">${best}</p>
      <div class="acts"><button class="main" id="next">${next[1]}</button><button id="again">Play again</button><button id="levels">All levels</button></div>
      ${set.length ? `<h2>Your answers</h2><ol class="answers">${set.map((q, i) => {
        const ok = run.picks[i] === q.answer;
        return `<li class="${ok ? "ok" : "no"}"><p>${esc(q.question)}</p><p><b>${ok ? "Right" : "Missed"}:</b> ${esc(q.choices[q.answer])}</p>${ok ? "" : `<p>You chose ${esc(q.choices[run.picks[i]])}. ${esc(q.why)}</p>`}<button class="link" data-report="${esc(q.id)}">${Store.reports()[q.id] ? "Reported" : "Report this question"}</button></li>`;
      }).join("")}</ol>` : ""}`;
      $("#next").onclick = () => go2(next[0], true);
      $("#again").onclick = () => {
        run = null;
        go2(at.key, true);
      };
      $("#levels").onclick = () => go2(chapter, true);
      bindReports2(set, at);
    },
    reports() {
      const list = Object.entries(Store.reports());
      app.innerHTML = head("Reported questions", "home") + (list.length ? `<p class="note">These are saved on this device. Tap “Send the list”, then choose Claude, email or any other app.</p>
        <button class="main" id="copy">Send the list</button>
        <ol class="answers">${list.map(([id, r]) => `<li><p>${esc(r.question)}</p><p>${esc(r.reason)}${r.note ? `: ${esc(r.note)}` : ""}</p><p>${esc(r.where)}</p></li>`).join("")}</ol>
        <textarea id="copy-text" readonly hidden aria-label="Reported questions as text"></textarea>` : `<p class="note">You have not reported any questions. While playing, tap “Report this question” on any question that looks wrong.</p>`);
      if (list.length) $("#copy").onclick = async () => {
        const text = list.map(([id, r]) => `${id}: ${r.question}
${r.reason}${r.note ? `: ${r.note}` : ""}`).join("\n\n");
        try {
          Phone.share(text);
        } catch (e) {
          const t = $("#copy-text");
          t.hidden = false;
          t.value = text;
          t.select();
          toast2("Select the text and copy it");
        }
      };
    }
  };
  let reporting = null;
  $("#report-cancel").onclick = () => $("#report").close();
  $("#report-form").onsubmit = (e) => {
    e.preventDefault();
    const { q, at, b } = reporting;
    Store.saveReport(q.id, {
      question: q.question,
      answer: q.choices[q.answer],
      reason: document.querySelector("[name=reason]:checked").value,
      note: $("#report-note").value.trim(),
      where: `${at.it.title}, ${SHELVES[at.it.shelf].part.toLowerCase()} ${at.part}, ${LEVELS[at.level]}`,
      at: (/* @__PURE__ */ new Date()).toISOString(),
      version: VERSION
    });
    b.textContent = "Reported";
    $("#report").close();
    toast2("Report saved. Thank you.");
  };
  let toastTimer;
  Puzzles.use({ app, head, stars, starsFor, go: go2 });
  Store.listen(() => {
    if (!Puzzles.playing(here) && !["quiz", "result"].includes(read2(here).view)) draw2();
  });
  addEventListener("hashchange", () => {
    const n = location.hash.slice(1) || "home";
    if (n !== here) show2(n);
  });
  show2(location.hash.slice(1) || "home");
  Store.connect();
}
