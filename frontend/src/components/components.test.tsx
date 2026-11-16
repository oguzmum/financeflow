import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import { cents } from "../lib/money";
import { Amount, AmountInput, CategoryChip, Field, KindBadge, Meter, Segmented } from ".";

describe("Amount", () => {
  it("signs and colors by kind", () => {
    const { container } = render(<Amount value={cents(4290)} kind="expense" />);
    const amount = container.querySelector(".ff-amount");
    // exact text: typographic minus and a no-break space before €
    expect(amount?.textContent).toBe("\u221242,90\u00a0€");
    expect(amount).toHaveClass("ff-amount--expense");
  });
});

describe("KindBadge and CategoryChip", () => {
  it("labels the kind in German", () => {
    render(<KindBadge kind="transfer" />);
    expect(screen.getByText("Umbuchung")).toHaveClass("ff-kind--transfer");
  });

  it("is a toggle button when clickable", async () => {
    const onClick = vi.fn();
    render(
      <CategoryChip
        main="Lebensmittel"
        sub="Supermarkt"
        costType="variable"
        pressed
        onClick={onClick}
      />,
    );
    const chip = screen.getByRole("button", { name: /Lebensmittel/ });
    expect(chip).toHaveAttribute("aria-pressed", "true");
    expect(chip).toHaveAttribute("title", "Lebensmittel › Supermarkt");
    await userEvent.click(chip);
    expect(onClick).toHaveBeenCalledOnce();
  });
});

describe("Field", () => {
  it("wires label, help and error to the control", () => {
    const { rerender } = render(
      <Field label="Betrag" help="Immer positiv">
        {(control) => <AmountInput {...control} defaultValue="6,14" />}
      </Field>,
    );
    const input = screen.getByLabelText("Betrag");
    expect(input).toHaveAttribute("inputmode", "decimal");
    expect(input).toHaveAccessibleDescription("Immer positiv");
    expect(input).not.toBeInvalid();

    rerender(
      <Field label="Betrag" help="Immer positiv" error="Betrag fehlt">
        {(control) => <AmountInput {...control} />}
      </Field>,
    );
    expect(screen.getByLabelText("Betrag")).toBeInvalid();
    expect(screen.getByRole("alert")).toHaveTextContent("Betrag fehlt");
  });
});

describe("Segmented", () => {
  function ScopeSwitch() {
    const [scope, setScope] = useState<"private" | "business">("private");
    return (
      <Segmented
        label="Bereich"
        value={scope}
        onChange={setScope}
        options={[
          { value: "private", label: "Privat" },
          { value: "business", label: "Geschäftlich" },
        ]}
      />
    );
  }

  it("presses exactly one option", async () => {
    render(<ScopeSwitch />);
    const business = screen.getByRole("button", { name: "Geschäftlich" });
    await userEvent.click(business);
    expect(business).toHaveAttribute("aria-pressed", "true");
    expect(screen.getByRole("button", { name: "Privat" })).toHaveAttribute("aria-pressed", "false");
  });
});

describe("Meter", () => {
  it("splits by share and stays empty without data", () => {
    const { container, rerender } = render(
      <Meter
        label="Fixkosten 75 Prozent"
        parts={[
          { label: "Fix", value: 300, color: "var(--fixed)" },
          { label: "Variabel", value: 100, color: "var(--variable)" },
        ]}
      />,
    );
    const bars = container.querySelectorAll(".ff-meter > i");
    expect((bars[0] as HTMLElement).style.width).toBe("75%");
    rerender(<Meter label="Keine Ausgaben" parts={[{ label: "Fix", value: 0, color: "red" }]} />);
    expect(container.querySelectorAll(".ff-meter > i")).toHaveLength(0);
  });
});
