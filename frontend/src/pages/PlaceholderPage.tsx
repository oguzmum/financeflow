import { ButtonLink, EmptyState, PageHeader } from "../components";

/** Stand-in for a screen that a later work package builds; keeps every route of the shell reachable. */
export function PlaceholderPage({ title, workPackage }: { title: string; workPackage: string }) {
  return (
    <>
      <PageHeader title={title} />
      <EmptyState title="Noch nicht gebaut">Dieser Bildschirm kommt mit {workPackage}.</EmptyState>
    </>
  );
}

export function NotFoundPage() {
  return (
    <>
      <PageHeader title="Seite nicht gefunden" />
      <EmptyState
        title="Diese Adresse gibt es nicht."
        action={<ButtonLink to="/">Zur Übersicht</ButtonLink>}
      />
    </>
  );
}
