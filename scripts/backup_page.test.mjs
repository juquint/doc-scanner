// Tests how the backup page searches, filters and sorts: node --test scripts/*.test.mjs
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import vm from "node:vm";

const read = path => readFileSync(new URL(`../${path}`, import.meta.url), "utf8");
const page = read("app/src/main/assets/backup-page.html");
const kinds = [...read("app/src/main/java/com/quint/docscanner/recognition/KindFinder.kt").matchAll(/Kind\("([^"]+)", "([^"]+)"\)/g)]
  .map(([, german, english]) => [german, english]);
const script = page.match(/<script id="search">([^]*?)<\/script>/)[1];
const search = vm.runInNewContext(`${script};Search`)([...kinds, ["Dokument", "Document"]]);

test("the page finds what the app finds", () => {
  assert.ok(kinds.length > 20);
  for (const { why, query, found, ...document } of JSON.parse(read("app/src/test/resources/search-cases.json"))) {
    assert.equal(search.matches(search.fieldsOf(document), search.wordsOf(query)), found, why);
  }
});

test("both days of a date range count, and documents without the date do not", () => {
  const document = { documentDate: "2026-03-01", addedAt: new Date(2026, 2, 5, 23, 59).getTime() };
  const isWithin = (...range) => search.isWithin(document, ...range);
  assert.ok(isWithin("document", "2026-03-01", "2026-03-01"));
  assert.ok(!isWithin("document", "2026-03-02", ""));
  assert.ok(!isWithin("document", "", "2026-02-28"));
  assert.ok(isWithin("added", "2026-03-05", "2026-03-05"));
  assert.ok(!search.isWithin({}, "document", "2026-01-01", ""));
  assert.ok(search.isWithin({}, "document", "", ""));
});

test("documents that tie come with the newest file first, as in the app", () => {
  const documents = search.newestFirst([2024, 2026, 2025].map(year => ({ name: `${year}`, fileModifiedAt: Date.UTC(year) })));
  for (const order of ["documentNewest", "documentOldest", "addedNewest"]) {
    assert.deepEqual(documents.toSorted(search.ORDERS[order]).map(document => document.name), ["2026", "2025", "2024"], order);
  }
});

test("names are in the order of the app, whatever their case", () => {
  const names = ["Zahnarzt", "Ärztin", "arzt"].map(name => ({ name }));
  assert.deepEqual(names.toSorted(search.ORDERS.nameAscending).map(({ name }) => name), ["arzt", "Zahnarzt", "Ärztin"]);
  assert.deepEqual([...search.foldersInOrder([{ name: "Wohnung" }, { name: "iPhone" }])].map(({ name }) => name), ["iPhone", "Wohnung"]);
});

test("an entry of a filter ignores case, but not whether it is ß or ss", () => {
  assert.equal(search.keyOf("ADAC Süd"), search.keyOf("adac SÜD"));
  assert.notEqual(search.keyOf("Straße"), search.keyOf("Strasse"));
  assert.equal(search.keyOf("İ"), "i");
  assert.notEqual(search.keyOf("ﬁ"), search.keyOf("fi"));
  assert.notEqual(search.keyOf("🚗"), search.keyOf("🚕"));
  assert.equal(search.keyOf(null), "");
});

test("documents without a date come last in both directions", () => {
  const documents = [{ name: "none" }, { name: "old", documentDate: "2024-01-01" }, { name: "new", documentDate: "2026-01-01" }];
  const sorted = order => documents.toSorted(search.ORDERS[order]).map(document => document.name);
  assert.deepEqual(sorted("documentNewest"), ["new", "old", "none"]);
  assert.deepEqual(sorted("documentOldest"), ["old", "new", "none"]);
  assert.deepEqual(sorted("nameAscending"), ["new", "none", "old"]);
});

test("special characters in a path do not change where a link leads", () => {
  const path = "Verträge & Co/Rechnung #5 100% <a>.pdf";
  const address = new URL(search.addressOf(path), "file:///backup/DocScanner.html");
  assert.equal(address.hash, "");
  assert.equal(decodeURIComponent(address.pathname), `/backup/${path}`);
});
