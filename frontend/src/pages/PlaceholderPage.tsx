import { ButtonLink, EmptyState, PageHeader } from "../components";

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
