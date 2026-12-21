package ke.geosurvey.geometry;

import ke.geosurvey.domain.Crs;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class UtmProjectionTest {

    @Test
    void equatorOnCentralMeridianIsFalseEasting() {
        double[] en = UtmProjection.toUtm(37, false, 0, 39);
        assertEquals(500_000.0, en[0], 1e-6);
        assertEquals(0.0, en[1], 1e-6);
    }

    @Test
    void oneDegreeNorthMatchesMeridianArcTimesScaleFactor() {
        // 1 degree of meridian arc at the equator = 110,574.39 m; UTM scale factor 0.9996
        double[] en = UtmProjection.toUtm(37, false, 1, 39);
        assertEquals(500_000.0, en[0], 1e-6);
        assertEquals(110_574.39 * 0.9996, en[1], 0.5);
    }

    @Test
    void southernHemisphereUsesFalseNorthing() {
        double[] en = UtmProjection.toUtm(37, true, -1, 39);
        assertEquals(10_000_000.0 - 110_574.39 * 0.9996, en[1], 0.5);
    }

    @Test
    void roundTripIsAccurateAcrossKenya() {
        double[][] places = {
                {-1.2921, 36.8219, 37},   // Nairobi
                {-0.3031, 36.0800, 37},   // Nakuru
                {0.5143, 35.2698, 36},    // Eldoret
                {-4.0435, 39.6682, 37},   // Mombasa
                {-0.4167, 36.9500, 37},   // Nyeri
                {3.9500, 34.0000, 36},    // far north
        };
        for (double[] p : places) {
            boolean south = p[0] < 0;
            int zone = (int) p[2];
            double[] en = UtmProjection.toUtm(zone, south, p[0], p[1]);
            double[] ll = UtmProjection.toLatLon(zone, south, en[0], en[1]);
            assertEquals(p[0], ll[0], 1e-9);
            assertEquals(p[1], ll[1], 1e-9);
        }
    }

    @Test
    void nairobiLandsWhereExpectedInZone37South() {
        double[] en = UtmProjection.toUtm(37, true, -1.2921, 36.8219);
        // Roughly 257 km east of the zone's false origin and 9.857 million m north
        assertTrue(en[0] > 250_000 && en[0] < 270_000, "easting " + en[0]);
        assertTrue(en[1] > 9_850_000 && en[1] < 9_865_000, "northing " + en[1]);
    }

    @Test
    void crsConvertsToLatLon() {
        Crs crs = Crs.utm(37, true);
        double[] ll = crs.toLatLon(500_000, 10_000_000);
        assertEquals(0.0, ll[0], 1e-9);
        assertEquals(39.0, ll[1], 1e-9);
    }

    @Test
    void invalidZoneIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> UtmProjection.toUtm(61, false, 0, 0));
    }
}
