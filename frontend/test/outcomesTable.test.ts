import { describe, expect, it } from "vitest";
import { cellValue, nextSort, sortRows, type SortState } from "../src/outcomesTable";

describe("cellValue", () => {
  it("shows the count in counts mode", () => {
    expect(cellValue(2344, 2344, "counts")).toBe("2,344");
  });

  it("percentOfChannelCallsIncludesPending: pending is a share of all calls and the six shares add up to 100%", () => {
    const outcomes = { booked: 556, qualified_lead: 513, not_qualified: 757, missed: 317, voicemail: 175, pending: 26 };
    const calls = 2344;
    expect(cellValue(outcomes.pending, calls, "percent")).toBe("1.1%");
    expect(cellValue(outcomes.booked, calls, "percent")).toBe("23.7%");
    const total = Object.values(outcomes).reduce((a, n) => a + n / calls, 0);
    expect(total).toBeCloseTo(1, 12);
  });

  it("is n/a, never 0%, when there are no calls", () => {
    expect(cellValue(0, 0, "percent")).toBe("n/a");
  });
});

describe("sortRows", () => {
  const rows = [
    { name: "a", calls: 10, bookedRate: 0.2, qualifiedOrBetterRate: 0.5 },
    { name: "b", calls: 30, bookedRate: 0.1, qualifiedOrBetterRate: 0.3 },
    { name: "c", calls: 20, bookedRate: 0.3, qualifiedOrBetterRate: 0.4 },
  ];
  const by = (s: SortState) => sortRows(rows, s).map((r) => r.name).join("");

  it("sortByQualifiedOrBooked", () => {
    expect(by({ key: "qualifiedOrBetterRate", dir: "desc" })).toBe("acb");
    expect(by({ key: "qualifiedOrBetterRate", dir: "asc" })).toBe("bca");
    expect(by({ key: "bookedRate", dir: "desc" })).toBe("cab");
    expect(by({ key: "calls", dir: "desc" })).toBe("bca");
  });

  it("puts n/a (null) rates last in either direction", () => {
    const withNull = [...rows, { name: "z", calls: 0, bookedRate: null, qualifiedOrBetterRate: null }];
    expect(sortRows(withNull, { key: "bookedRate", dir: "desc" }).map((r) => r.name).join("")).toBe("cabz");
    expect(sortRows(withNull, { key: "bookedRate", dir: "asc" }).map((r) => r.name).join("")).toBe("bacz");
  });

  it("does not mutate its input", () => {
    const copy = [...rows];
    sortRows(rows, { key: "calls", dir: "asc" });
    expect(rows).toEqual(copy);
  });

  it("keeps rows that match the pin predicate at the end", () => {
    const pinned = sortRows(rows, { key: "calls", dir: "desc" }, (r) => r.name === "b").map((r) => r.name).join("");
    expect(pinned).toBe("cab");
  });
});

describe("nextSort", () => {
  it("clicking a new column sorts it high to low", () => {
    expect(nextSort({ key: "calls", dir: "desc" }, "bookedRate")).toEqual({ key: "bookedRate", dir: "desc" });
  });
  it("clicking the same column flips the direction", () => {
    expect(nextSort({ key: "bookedRate", dir: "desc" }, "bookedRate")).toEqual({ key: "bookedRate", dir: "asc" });
    expect(nextSort({ key: "bookedRate", dir: "asc" }, "bookedRate")).toEqual({ key: "bookedRate", dir: "desc" });
  });
});
