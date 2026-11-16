import type { ComponentProps } from "react";
import { Link } from "react-router";

type Variant = "primary" | "secondary" | "ghost" | "danger";

type Look = {
  variant?: Variant;
  /** 48px tall, e.g. the capture "Speichern" */
  large?: boolean;
  block?: boolean;
};

function buttonClass({ variant = "secondary", large, block }: Look, extra?: string): string {
  return ["ff-btn", `ff-btn--${variant}`, large && "ff-btn--lg", block && "ff-btn--block", extra]
    .filter(Boolean)
    .join(" ");
}

/** Button (WP-17). `type` defaults to "button" so it never submits a form by accident. */
export function Button({
  variant,
  large,
  block,
  className,
  type = "button",
  ...props
}: Look & ComponentProps<"button">) {
  return (
    <button type={type} className={buttonClass({ variant, large, block }, className)} {...props} />
  );
}

/** A router link that looks like a button. */
export function ButtonLink({
  variant,
  large,
  block,
  className,
  ...props
}: Look & ComponentProps<typeof Link>) {
  return <Link className={buttonClass({ variant, large, block }, className)} {...props} />;
}
