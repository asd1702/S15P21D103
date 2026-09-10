FROM flyway/flyway:11.15.0

ENV FLYWAY_LOCATIONS=filesystem:/flyway/sql \
    FLYWAY_VALIDATE_MIGRATION_NAMING=true

COPY migrations/ /flyway/sql/
