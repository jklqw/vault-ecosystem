-- Initializes isolated PostgreSQL 16 databases for all 4 stateful services.
-- Executed once by the official postgres:16-alpine entrypoint on empty volume.

CREATE DATABASE drive_db;
CREATE DATABASE memoir_db;
CREATE DATABASE syncboard_db;
CREATE DATABASE hearth_db;
