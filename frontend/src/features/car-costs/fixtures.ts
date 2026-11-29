import type { Car, CarInput, CarSettings, CostDetails, CustomField, KeyFigures } from "./model";

/** Fictional cars for tests (the repo is public: no real offers or dealers). */
export const SETTINGS: CarSettings = {
  kmPerYear: 15000,
  holdingMonths: 72,
  fuelPrice: 1.8,
  electricityPrice: 0.35,
  opportunityRate: 0,
  defaultAcquisition: "financing",
  defaultDownPaymentPermille: 200,
  defaultInterestRate: 3.99,
  defaultTermMonths: 48,
  defaultBalloonPermille: 350,
  defaultResalePermille: 400,
  standardTerms: "Standard: 20 % an, 3,99 %, 48 M, 35 % Schlussrate",
};

export const FIELDS: CustomField[] = [
  { id: 1, name: "Anhängelast", kind: "number", unit: "kg", usedBy: 2 },
  { id: 2, name: "Farbe", kind: "text", usedBy: 1 },
];

export function carData(partial: Partial<CarInput> = {}): CarInput {
  return {
    make: "Testmarke",
    model: "Kombi",
    condition: "new",
    archived: false,
    price: 3000000,
    drive: "combustion",
    fuelConsumption: 6.5,
    tankLiters: 50,
    insurancePerYear: 60000,
    taxPerYear: 15000,
    maintenancePerYear: 50000,
    acquisition: { kind: "standard" },
    costItems: [],
    customValues: [],
    ...partial,
  };
}

export function keyFigures(partial: Partial<KeyFigures> = {}): KeyFigures {
  return {
    fullCostPerMonth: 50000,
    fromAccountPerMonth: 45000,
    costPerKm: 40,
    months: 72,
    acquisitionUsed: "financing",
    standard: true,
    rangeFuelKm: 769,
    hints: [],
    ...partial,
  };
}

export function car(
  id: number,
  data: Partial<CarInput> = {},
  figures: Partial<KeyFigures> = {},
): Car {
  return { id, data: carData(data), keyFigures: keyFigures(figures) };
}

export function details(partial: Partial<CostDetails> = {}): CostDetails {
  return {
    breakdown: [
      { kind: "loss_in_value", label: "Wertverlust", amount: 25000 },
      { kind: "interest", label: "Zinsen", amount: 5000 },
      { kind: "insurance", label: "Versicherung", amount: 5000 },
      { kind: "tax", label: "Steuer", amount: 1250 },
      { kind: "maintenance", label: "Wartung & Reifen", amount: 4167 },
      { kind: "energy", label: "Energie", amount: 9583 },
    ],
    oneOffs: [],
    opportunityInterest: 0,
    energyPerMonth: 9583,
    fixedPerMonth: 10417,
    ...partial,
  };
}

/** Three cars: an electric one (cheapest), a combustion one, a plug-in hybrid with an own leasing offer. */
export const CARS: Car[] = [
  car(
    1,
    {
      make: "Volta",
      model: "E3",
      drive: "electric",
      fuelConsumption: undefined,
      tankLiters: undefined,
      electricConsumption: 16.5,
      batteryKwh: 58,
      price: 3600000,
      powerHp: 204,
      body: "compact",
      dealer: "Autohaus Nord",
      customValues: [{ fieldId: 1, numberValue: 750 }],
    },
    {
      fullCostPerMonth: 48000,
      fromAccountPerMonth: 52000,
      costPerKm: 38,
      rangeFuelKm: undefined,
      rangeElectricKm: 352,
    },
  ),
  car(
    2,
    {
      make: "Brennwerk",
      model: "Tourer",
      variant: "1.5",
      price: 2800000,
      powerHp: 150,
      body: "estate",
      condition: "used",
      firstRegistration: "2023-03",
      mileageKm: 28000,
      dealer: "Gebrauchtwagen Süd",
      customValues: [
        { fieldId: 1, numberValue: 1500 },
        { fieldId: 2, textValue: "blau" },
      ],
    },
    { fullCostPerMonth: 55000, fromAccountPerMonth: 47000, costPerKm: 44 },
  ),
  car(
    3,
    {
      make: "Hybrida",
      model: "Plus",
      drive: "plugin_hybrid",
      electricConsumption: 18,
      electricSharePercent: 50,
      batteryKwh: 19,
      fuelConsumption: 5.5,
      tankLiters: 45,
      price: 4200000,
      powerHp: 272,
      body: "suv",
      acquisition: {
        kind: "leasing",
        specialPayment: 300000,
        monthlyRate: 39900,
        termMonths: 36,
        kmLimitPerYear: 10000,
        excessKmPrice: 0.12,
        fees: 120000,
      },
    },
    {
      fullCostPerMonth: 68000,
      fromAccountPerMonth: 61000,
      costPerKm: 54,
      months: 36,
      acquisitionUsed: "leasing",
      standard: false,
      rangeElectricKm: 95,
      rangeFuelKm: 642,
      hints: ["Mehrkilometer: 5.000 km/J über der Grenze"],
    },
  ),
];
