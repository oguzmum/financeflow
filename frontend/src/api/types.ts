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

export type CaptureSetting = Schemas["CaptureSetting"];
export type SystemInfo = Schemas["SystemInfo"];

// Category restructuring (WP-45)
export type BookingReassign = Schemas["BookingReassign"];
export type CategoryMerge = Schemas["CategoryMerge"];
export type CategoryMove = Schemas["CategoryMove"];
export type CostTypeChange = Schemas["CostTypeChange"];
export type RestructureGuard = Schemas["RestructureGuard"];
export type RestructurePreview = Schemas["RestructurePreview"];
export type ImportAccountPreview = Schemas["ImportAccountPreview"];
export type ImportBatch = Schemas["ImportBatch"];
export type ImportPreview = Schemas["ImportPreview"];
export type ImportProblem = Schemas["ImportProblem"];
export type ImportProblemType = ImportProblem["type"];
export type ImportRun = Schemas["ImportRun"];
export type ImportMappingChoices = Schemas["ImportMappingChoices"];
export type ImportSourceKey = Schemas["ImportSourceKey"];
export type ImportUnmappedAccount = Schemas["ImportUnmappedAccount"];
export type ImportUnmappedCategory = Schemas["ImportUnmappedCategory"];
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

// Standing orders (WP-39/WP-40)
export type AmountVersion = Schemas["AmountVersion"];
export type BookingOrigin = Schemas["BookingOrigin"];
export type Occurrence = Schemas["Occurrence"];
export type OccurrenceStatus = Schemas["OccurrenceStatus"];
export type OverviewItem = Schemas["OverviewItem"];
export type OverviewSection = Schemas["OverviewSection"];
export type PaidFromItem = Schemas["PaidFromItem"];
export type PlannedAmountChange = Schemas["PlannedAmountChange"];
export type StandingOrder = Schemas["StandingOrder"];
export type StandingOrderCreate = Schemas["StandingOrderCreate"];
export type StandingOrderInterval = Schemas["StandingOrderInterval"];
export type StandingOrderKind = Schemas["StandingOrderKind"];
export type StandingOrderOverview = Schemas["StandingOrderOverview"];
export type StandingOrderSummary = Schemas["StandingOrderSummary"];
export type StandingOrderUpdate = Schemas["StandingOrderUpdate"];
export type TransferRecommendation = Schemas["TransferRecommendation"];

// Financings (WP-42)
export type Financing = Schemas["Financing"];
export type FinancingBalanceCheck = Schemas["FinancingBalanceCheck"];
export type FinancingCreate = Schemas["FinancingCreate"];
export type FinancingExtraPayment = Schemas["FinancingExtraPayment"];
export type FinancingPayment = Schemas["FinancingPayment"];
export type FinancingPaymentKind = Schemas["FinancingPaymentKind"];
export type FinancingPreview = Schemas["FinancingPreview"];
export type FinancingSummary = Schemas["FinancingSummary"];
export type FinancingTerms = Schemas["FinancingTerms"];
export type ActiveRepaymentPlan = Schemas["ActiveRepaymentPlan"];
export type ActiveRepaymentPlanView = Schemas["ActiveRepaymentPlanView"];
export type RepaymentFunding = Schemas["RepaymentFunding"];
export type RepaymentAllocation = Schemas["RepaymentAllocation"];
export type RepaymentComparison = Schemas["RepaymentComparison"];
export type RepaymentComparisonInput = Schemas["RepaymentComparisonInput"];
export type RepaymentChoice = Schemas["RepaymentChoice"];
export type RepaymentPot = Schemas["RepaymentPot"];
export type RepaymentPlan = Schemas["RepaymentPlan"];
export type RepaymentPlanInput = Schemas["RepaymentPlanInput"];
export type RepaymentScenario = Schemas["RepaymentScenario"];
export type RepaymentScenarioKind = Schemas["RepaymentScenarioKind"];
export type RepaymentSettings = Schemas["RepaymentSettings"];
export type RepaymentSettingsView = Schemas["RepaymentSettingsView"];
export type RepaymentTransfer = Schemas["RepaymentTransfer"];

/** The kinds the capture form offers; corrections are created on the account screen only (WP-18). */
export type CaptureKind = Exclude<BookingKind, "correction">;
