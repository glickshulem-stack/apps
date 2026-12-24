const Store = (() => {
  let data = { best: {}, reports: {} };
  try {
    data = { ...data, ...JSON.parse(Phone.load()) };
  } catch (e) {
  }
  const keep = () => Phone.save(JSON.stringify(data));
  return {
    connect() {
    },
    listen() {
    },
    cloud: "phone",
    best: (key) => data.best[key],
    saveScore(key, right) {
      const before = data.best[key];
      if (before === void 0 || right > before) {
        data.best[key] = right;
        keep();
      }
      return before;
    },
    reports: () => data.reports,
    saveReport(id, r) {
      data.reports[id] = r;
      keep();
    }
  };
})();
window.goBack = () => {
  const open = document.querySelector("dialog[open]");
  if (open) {
    open.close();
    return true;
  }
  const to = document.querySelector("#app .back, #app #levels");
  if (to) to.click();
  return !!to;
};
