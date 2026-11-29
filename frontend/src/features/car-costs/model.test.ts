import { describe, expect, it } from "vitest";
import { parseIds } from "./ComparisonPage";
import { CARS, FIELDS, SETTINGS, car, details } from "./fixtures";
import {
  DEFAULT_VIEW,
  activeFilterCount,
  bestIndexes,
  breakdownRows,
  carCount,
  cheapestId,
  emptyCarForm,
  formFromCar,
  moveColumn,
  nextCarForm,
  nextSort,
  parseDecimal,
  parseInteger,
  parseMonthYear,
  parseView,
  sameSettings,
  serverCarErrors,
  settingsForm,
  sortCars,
  standardAsOffer,
  standardSummary,
  toCarInput,
  toSettings,
  toggleColumn,
  visibleCars,
  visibleColumns,
  writeView,
  type CarForm,
} from "./model";

const ids = (cars: { id: number }[]) => cars.map((c) => c.id);

describe("sorting", () => {
  it("sorts by full cost ascending by default and the other way round", () => {
    expect(ids(sortCars(CARS, "fullCost", "asc"))).toEqual([1, 2, 3]);
    expect(ids(sortCars(CARS, "fullCost", "desc"))).toEqual([3, 2, 1]);
  });

  it("sorts by price, power, range and name", () => {
    expect(ids(sortCars(CARS, "price", "asc"))).toEqual([2, 1, 3]);
    expect(ids(sortCars(CARS, "power", "desc"))).toEqual([3, 1, 2]);
    expect(ids(sortCars(CARS, "range", "desc"))).toEqual([2, 3, 1]);
    expect(ids(sortCars(CARS, "vehicle", "asc"))).toEqual([2, 3, 1]);
  });

  it("sorts by a custom field and puts cars without a value last in both directions", () => {
    expect(ids(sortCars(CARS, "f1", "asc"))).toEqual([1, 2, 3]);
    expect(ids(sortCars(CARS, "f1", "desc"))).toEqual([2, 1, 3]);
    expect(ids(sortCars(CARS, "f2", "desc"))).toEqual([2, 3, 1]);
  });

  it("toggles the direction on a second click and starts ascending on a new column", () => {
    expect(nextSort(DEFAULT_VIEW, "fullCost")).toEqual({ sort: "fullCost", dir: "desc" });
    expect(nextSort({ ...DEFAULT_VIEW, dir: "desc" }, "price")).toEqual({
      sort: "price",
      dir: "asc",
    });
  });
});

describe("filters", () => {
  it("filters by text, drive, body, condition, acquisition, price and full cost", () => {
    const view = (patch: Partial<typeof DEFAULT_VIEW>) => ({ ...DEFAULT_VIEW, ...patch });
    expect(ids(visibleCars(CARS, view({ query: "nord" })))).toEqual([1]);
    expect(ids(visibleCars(CARS, view({ query: "brennwerk tourer" })))).toEqual([2]);
    expect(ids(visibleCars(CARS, view({ drive: "plugin_hybrid" })))).toEqual([3]);
    expect(ids(visibleCars(CARS, view({ body: "estate" })))).toEqual([2]);
    expect(ids(visibleCars(CARS, view({ condition: "used" })))).toEqual([2]);
    expect(ids(visibleCars(CARS, view({ acquisition: "own" })))).toEqual([3]);
    expect(ids(visibleCars(CARS, view({ acquisition: "standard" })))).toEqual([1, 2]);
    expect(ids(visibleCars(CARS, view({ priceFrom: 30000, priceTo: 40000 })))).toEqual([1]);
    expect(ids(visibleCars(CARS, view({ fullCostTo: 500 })))).toEqual([1]);
  });

  it("counts active filters and the shown cars", () => {
    expect(activeFilterCount(DEFAULT_VIEW)).toBe(0);
    expect(
      activeFilterCount({
        ...DEFAULT_VIEW,
        query: "x",
        priceFrom: 1,
        priceTo: 2,
        drive: "electric",
      }),
    ).toBe(3);
    expect(carCount(12, 31)).toBe("12 von 31 Autos");
    expect(carCount(1, 1)).toBe("1 Auto");
  });

  it("finds the cheapest car", () => {
    expect(cheapestId(CARS)).toBe(1);
    expect(cheapestId([])).toBeUndefined();
  });
});

describe("view in the URL", () => {
  it("round-trips and leaves defaults out", () => {
    const view = {
      ...DEFAULT_VIEW,
      query: "kombi",
      drive: "electric" as const,
      acquisition: "own" as const,
      priceTo: 40000,
      archived: true,
      sort: "f1" as const,
      dir: "desc" as const,
      columns: ["price" as const, "f2" as const],
    };
    const params = writeView(new URLSearchParams("ids=1"), view);
    expect(params.get("ids")).toBe("1");
    expect(params.get("cols")).toBe("price,f2");
    expect(parseView(params)).toEqual(view);
    expect(writeView(new URLSearchParams(), DEFAULT_VIEW).toString()).toBe("");
  });

  it("ignores unknown values", () => {
    const view = parseView(
      new URLSearchParams("drive=diesel&sort=nonsense&pmin=abc&cols=price,foo,f3"),
    );
    expect(view.drive).toBeUndefined();
    expect(view.sort).toBe("fullCost");
    expect(view.priceFrom).toBeUndefined();
    expect(view.columns).toEqual(["price", "f3"]);
  });

  it("parses the comparison ids", () => {
    expect(parseIds("3,7,3,x,12,15,20")).toEqual([3, 7, 12, 15]);
    expect(parseIds(null)).toEqual([]);
  });
});

describe("columns", () => {
  it("toggles, moves and drops columns of deleted fields", () => {
    expect(toggleColumn(["price", "drive"], "price")).toEqual(["drive"]);
    expect(toggleColumn(["price"], "f1")).toEqual(["price", "f1"]);
    expect(moveColumn(["price", "drive", "f1"], "f1", -1)).toEqual(["price", "f1", "drive"]);
    expect(moveColumn(["price", "drive"], "price", -1)).toEqual(["price", "drive"]);
    expect(visibleColumns(["price", "f1", "f9"], FIELDS).map((c) => c.label)).toEqual([
      "Preis",
      "Anhängelast (kg)",
    ]);
  });
});

describe("comparison", () => {
  it("marks the best value, none on a tie of all or with fewer than two values", () => {
    expect(bestIndexes([500, 400, 400], "low")).toEqual([1, 2]);
    expect(bestIndexes([150, 272, undefined], "high")).toEqual([1]);
    expect(bestIndexes([300, 300], "low")).toEqual([]);
    expect(bestIndexes([300, undefined], "low")).toEqual([]);
  });

  it("puts loss in value and leasing in one row and extras by name", () => {
    const rows = breakdownRows([
      details({
        breakdown: [
          { kind: "loss_in_value", label: "Wertverlust", amount: 100 },
          { kind: "insurance", label: "Versicherung", amount: 20 },
          { kind: "extra", label: "Stellplatz", amount: 5 },
        ],
      }),
      details({
        breakdown: [
          { kind: "leasing", label: "Leasing", amount: 300 },
          { kind: "insurance", label: "Versicherung", amount: 30 },
        ],
      }),
    ]);
    expect(rows.map((r) => [r.label, r.amounts])).toEqual([
      ["Wertverlust / Leasing", [100, 300]],
      ["Versicherung", [20, 30]],
      ["Stellplatz", [5, undefined]],
    ]);
  });
});

describe("car form", () => {
  const filled = (patch: Partial<CarForm> = {}): CarForm => ({
    ...emptyCarForm(),
    make: "Testmarke",
    model: "Kombi",
    price: "30.000,00",
    fuelConsumption: "6,5",
    insurance: "600,00",
    ...patch,
  });

  it("builds the input with only the fields of the chosen drive", () => {
    const { input, errors } = toCarInput(
      filled({ electricConsumption: "17", batteryKwh: "58", tankLiters: "50" }),
      [],
    );
    expect(errors).toEqual({});
    expect(input).toMatchObject({
      make: "Testmarke",
      price: 3000000,
      drive: "combustion",
      fuelConsumption: 6.5,
      tankLiters: 50,
      insurancePerYear: 60000,
      taxPerYear: 0,
      acquisition: { kind: "standard" },
    });
    expect(input?.electricConsumption).toBeUndefined();
    expect(input?.batteryKwh).toBeUndefined();
  });

  it("reports missing and malformed fields with the API field names", () => {
    const { input, errors } = toCarInput(
      {
        ...emptyCarForm(),
        drive: "plugin_hybrid",
        acquisition: "financing",
        condition: "used",
        firstRegistration: "13/2023",
        costItems: [{ name: "", amount: "100" }],
        custom: { 1: "viel" },
      },
      FIELDS,
    );
    expect(input).toBeUndefined();
    expect(Object.keys(errors)).toEqual(
      expect.arrayContaining([
        "make",
        "model",
        "price",
        "firstRegistration",
        "fuelConsumption",
        "electricConsumption",
        "electricSharePercent",
        "acquisition.downPayment",
        "acquisition.interestRate",
        "acquisition.termMonths",
        "acquisition.balloon",
        "costItems[0].name",
        "custom.1",
      ]),
    );
  });

  it("sends a leasing offer and custom values", () => {
    const { input } = toCarInput(
      filled({
        acquisition: "leasing",
        specialPayment: "0",
        monthlyRate: "399,00",
        leasingTerm: "36",
        kmLimit: "10.000",
        custom: { 1: "1500", 2: "blau" },
      }),
      FIELDS,
    );
    expect(input?.acquisition).toEqual({
      kind: "leasing",
      specialPayment: 0,
      monthlyRate: 39900,
      termMonths: 36,
      kmLimitPerYear: 10000,
      excessKmPrice: 0,
      fees: 0,
    });
    expect(input?.customValues).toEqual([
      { fieldId: 1, numberValue: 1500 },
      { fieldId: 2, textValue: "blau" },
    ]);
  });

  it("round-trips a stored car through the form", () => {
    const stored = CARS[2]!.data;
    const { input } = toCarInput(formFromCar(stored), FIELDS);
    expect(input).toEqual({
      ...stored,
      variant: undefined,
      dealer: undefined,
      offerUrl: undefined,
      note: undefined,
    });
  });

  it("fills the own offer from the standard and keeps the running costs for the next car", () => {
    const offer = standardAsOffer(filled(), SETTINGS);
    expect(offer).toMatchObject({
      acquisition: "financing",
      downPayment: "6.000,00",
      interestRate: "3,990",
      termMonths: "48",
      balloon: "10.500,00",
    });
    const next = nextCarForm({
      ...filled({ dealer: "Autohaus" }),
      costItems: [{ name: "Stellplatz", amount: "600" }],
    });
    expect(next).toMatchObject({
      make: "Testmarke",
      dealer: "Autohaus",
      insurance: "600,00",
      model: "",
      price: "",
    });
    expect(next.costItems).toEqual([{ name: "Stellplatz", amount: "600" }]);
  });

  it("maps server errors of custom values to the field", () => {
    expect(
      serverCarErrors({ "customValues[1].textValue": "zu lang", price: "zu hoch" }, [
        { fieldId: 1 },
        { fieldId: 2 },
      ]),
    ).toEqual({ "custom.2": "zu lang", price: "zu hoch" });
  });

  it("parses German numbers and months", () => {
    expect(parseDecimal("6,5", 1)).toBe(6.5);
    expect(parseDecimal("6,55", 1)).toBeNull();
    expect(parseInteger("15.000")).toBe(15000);
    expect(parseInteger("15,5")).toBeNull();
    expect(parseMonthYear("3/2023")).toBe("2023-03");
    expect(parseMonthYear("2023-03")).toBeNull();
  });

  it("keeps an unchanged car unchanged", () => {
    const stored = car(9).data;
    expect(toCarInput(formFromCar(stored), []).input).toMatchObject({ price: stored.price });
  });
});

describe("settings form", () => {
  it("round-trips the settings and describes the standard", () => {
    const parsed = toSettings(settingsForm(SETTINGS));
    expect(parsed.errors).toEqual({});
    expect(sameSettings(parsed.settings!, SETTINGS)).toBe(true);
    expect(standardSummary(SETTINGS)).toBe(
      "Finanzierung 20 % an, 3,990 %, 48 M, 35 % Schlussrate, Restwert 40 %",
    );
    expect(standardSummary({ ...SETTINGS, defaultAcquisition: "cash" })).toBe("Bar, Restwert 40 %");
  });

  it("reports malformed values", () => {
    const parsed = toSettings({
      ...settingsForm(SETTINGS),
      fuelPrice: "1,8000",
      kmPerYear: "viel",
    });
    expect(parsed.settings).toBeUndefined();
    expect(Object.keys(parsed.errors).sort()).toEqual(["fuelPrice", "kmPerYear"]);
  });
});
