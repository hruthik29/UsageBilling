import { run } from "./engine/meterline.js";

const $ = (id) => document.getElementById(id);
const el = (tag, props = {}, ...kids) => {
  const n = Object.assign(document.createElement(tag), props);
  n.append(...kids);
  return n;
};
const money = (cents) => (cents / 100).toLocaleString("en-US", { style: "currency", currency: "USD" });
const month = (m) => new Date(`${m}-15T00:00:00Z`).toLocaleDateString("en-US", { month: "long", timeZone: "UTC" });

function way(name, cents, owed) {
  const gap = cents - owed;
  const verdict = gap === 0 ? "Exactly right" : `${money(Math.abs(gap))} ${gap > 0 ? "too much" : "too little"}`;
  return el("div", { className: `way ${gap ? "" : "ok"}` }, el("span", { textContent: name }), el("b", { textContent: money(cents) }), el("em", { textContent: verdict }));
}

function draw() {
  const [late, repeat] = [Number($("late").value), Number($("repeat").value)];
  $("lateOut").textContent = `${late}%`;
  $("repeatOut").textContent = `${repeat}%`;
  const r = JSON.parse(run(late, repeat, 7));
  $("owed").replaceChildren("The customer really owes ", el("strong", { textContent: money(r.owed) }), ".");
  $("ways").replaceChildren(
    way("Count events as they arrive", r.onArrival, r.owed),
    way("Drop repeats, and anything after the invoice", r.inTime, r.owed),
    way("meterline", r.meterline, r.owed));
  $("invoices").replaceChildren(...r.invoices.filter((i) => i.lines.length).map((i) =>
    el("div", { className: "invoice" }, el("h3", { textContent: `${month(i.month)} invoice` }),
      ...i.lines.map((l) => el("div", { className: l.month === i.month ? "" : "late" },
        el("span", { textContent: `${l.quantity.toLocaleString("en-US")} calls${l.month === i.month ? "" : `, late from ${month(l.month)}`}` }), el("span", { textContent: money(l.cents) }))),
      el("div", { className: "sum" }, el("span", { textContent: "Total" }), el("span", { textContent: money(i.lines.reduce((s, l) => s + l.cents, 0)) })))));
}
$("late").oninput = $("repeat").oninput = draw;
draw();
