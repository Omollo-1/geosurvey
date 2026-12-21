-- Migrate installations created with the earlier PostGIS-backed V1 schema.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = current_schema()
          AND table_name = 'survey_points'
          AND column_name = 'geom'
    ) THEN
        ALTER TABLE survey_points
            ADD COLUMN easting DOUBLE PRECISION,
            ADD COLUMN northing DOUBLE PRECISION,
            ADD COLUMN elevation DOUBLE PRECISION;

        EXECUTE 'UPDATE survey_points SET '
            || 'easting = ST_X(geom), northing = ST_Y(geom), elevation = ST_Z(geom)';

        ALTER TABLE survey_points
            ALTER COLUMN easting SET NOT NULL,
            ALTER COLUMN northing SET NOT NULL,
            ALTER COLUMN elevation SET NOT NULL,
            DROP COLUMN geom;

        DROP INDEX IF EXISTS survey_points_geom_idx;
    END IF;
END
$$;
