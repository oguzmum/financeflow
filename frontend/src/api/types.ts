import type { components } from "./schema";

type Schemas = components["schemas"];

export type Account = Schemas["Account"];
export type Booking = Schemas["Booking"];
export type BookingInput = Schemas["BookingInput"];
export type BookingKind = Schemas["BookingKind"];
export type BookingPage = Schemas["BookingPage"];
export type Category = Schemas["Category"];
export type CategoryTrees = Schemas["CategoryTrees"];
export type CategoryKind = Schemas["CategoryKind"];
export type Problem = Schemas["Problem"];

/** The kinds the capture form offers; corrections are created on the account screen only (WP-18). */
export type CaptureKind = Exclude<BookingKind, "correction">;
