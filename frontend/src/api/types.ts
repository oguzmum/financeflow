import type { components } from "./schema";

type Schemas = components["schemas"];

export type Account = Schemas["Account"];
export type AccountCreate = Schemas["AccountCreate"];
export type AccountKind = Schemas["AccountKind"];
export type AccountUpdate = Schemas["AccountUpdate"];
export type BackupStatus = Schemas["BackupStatus"];
export type BalanceCorrectionResult = Schemas["BalanceCorrectionResult"];
export type Booking = Schemas["Booking"];
export type BookingInput = Schemas["BookingInput"];
export type BookingKind = Schemas["BookingKind"];
export type BookingPage = Schemas["BookingPage"];
export type Category = Schemas["Category"];
export type CategoryCreate = Schemas["CategoryCreate"];
export type CategoryUpdate = Schemas["CategoryUpdate"];
export type CostType = Schemas["CostType"];
export type CategoryTrees = Schemas["CategoryTrees"];
export type CategoryKind = Schemas["CategoryKind"];
export type ImportAccountPreview = Schemas["ImportAccountPreview"];
export type ImportBatch = Schemas["ImportBatch"];
export type ImportPreview = Schemas["ImportPreview"];
export type ImportProblem = Schemas["ImportProblem"];
export type ImportProblemType = ImportProblem["type"];
export type Problem = Schemas["Problem"];
export type Scope = Schemas["Scope"];
export type EtfStatus = Schemas["EtfStatus"];
export type SavingsPlan = Schemas["SavingsPlan"];
export type SavingsPlanEtf = Schemas["SavingsPlanEtf"];
export type SavingsPlanEtfInput = Schemas["SavingsPlanEtfInput"];
export type SavingsPlanAllocation = Schemas["SavingsPlanAllocation"];
export type CompoundInterest = Schemas["CompoundInterest"];
export type CompoundResult = Schemas["CompoundResult"];
export type CompoundValue = Schemas["CompoundValue"];

/** The kinds the capture form offers; corrections are created on the account screen only (WP-18). */
export type CaptureKind = Exclude<BookingKind, "correction">;
