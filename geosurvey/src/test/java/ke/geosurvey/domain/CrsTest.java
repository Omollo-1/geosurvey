package ke.geosurvey.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CrsTest {

    @Test
    void kenyanUtmZonesAreSupported() {
        Crs c = new Crs(32737);
        assertEquals(37, c.zone());
        assertTrue(c.south());
        assertEquals("WGS 84 / UTM zone 37S", c.label());
        assertFalse(new Crs(32636).south());
    }

    @Test
    void unsupportedCodesAreRejectedWithAHelpfulMessage() {
        var ex = assertThrows(IllegalArgumentException.class, () -> new Crs(4326));
        assertTrue(ex.getMessage().contains("32737"));
        assertThrows(IllegalArgumentException.class, () -> new Crs(21097)); // Arc 1960 / UTM 37S
    }

    @Test
    void factoryBuildsTheRightCode() {
        assertEquals(32737, Crs.utm(37, true).epsg());
        assertEquals(32636, Crs.utm(36, false).epsg());
    }
}
