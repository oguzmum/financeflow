import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { HoverChart } from ".";

const points = [
  {
    x: 100,
    title: "Januar 2026",
    rows: [{ label: "Kontostand", value: "100,00 €" }],
    dots: [{ y: 50 }],
  },
  {
    x: 200,
    title: "Februar 2026",
    rows: [{ label: "Kontostand", value: "250,00 €" }],
    dots: [{ y: 40 }],
  },
];

function setup() {
  const { container } = render(
    <HoverChart width={300} height={100} top={10} bottom={90} label="Verlauf" points={points}>
      <line x1={0} x2={300} y1={50} y2={50} />
    </HoverChart>,
  );
  const svg = screen.getByRole("img", { name: "Verlauf" });
  // jsdom has no layout: the chart is drawn 600px wide, twice the viewBox
  svg.getBoundingClientRect = () => ({ left: 0, top: 0, width: 600, height: 200 }) as DOMRect;
  return { container, svg };
}

describe("HoverChart", () => {
  it("shows month, year and amount of the nearest point on hover", () => {
    const { container, svg } = setup();
    expect(container.querySelector(".ff-chart-tip")).toBeNull();

    fireEvent.pointerMove(svg, { clientX: 380, pointerType: "mouse" }); // viewBox x 190 → Februar
    const tip = container.querySelector(".ff-chart-tip");
    expect(tip?.textContent).toContain("Februar 2026");
    expect(tip?.textContent).toContain("250,00 €");
    expect(screen.getByTestId("chart-hover-marks").querySelectorAll("circle")).toHaveLength(1);

    fireEvent.pointerMove(svg, { clientX: 190, pointerType: "mouse" }); // x 95 → Januar
    expect(container.querySelector(".ff-chart-tip")?.textContent).toContain("Januar 2026");

    fireEvent.pointerLeave(svg, { pointerType: "mouse" });
    expect(container.querySelector(".ff-chart-tip")).toBeNull();
  });

  it("keeps the tooltip after a tap until the next one", () => {
    const { container, svg } = setup();
    fireEvent.pointerDown(svg, { clientX: 210, pointerType: "touch" });
    fireEvent.pointerLeave(svg, { pointerType: "touch" });
    expect(container.querySelector(".ff-chart-tip")?.textContent).toContain("Januar 2026");
  });
});
