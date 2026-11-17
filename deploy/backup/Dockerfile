# Backup sidecar (ADR-0007): pg_dump + restore check + retention + status file.
# Same image as the database (compose.yaml), so pg_dump, pg_restore and the throwaway check instance match the
# server's major version. Keep the tag in sync with the db service.
ARG POSTGRES_IMAGE=postgres:18.6-alpine
FROM ${POSTGRES_IMAGE}

COPY --chmod=755 *.sh /opt/financeflow-backup/
COPY --chmod=644 expected-values.sql /opt/financeflow-backup/

# Runs as root: the throwaway instance is started as `postgres` via gosu, written files get BACKUP_UID/BACKUP_GID.
# No ports, no network beyond the compose network.
ENTRYPOINT ["/opt/financeflow-backup/entrypoint.sh"]
CMD ["schedule"]
