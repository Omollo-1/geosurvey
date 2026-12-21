package ke.geosurvey.domain;

import ke.geosurvey.geometry.UtmProjection;

/**
 * Coordinate reference system of a survey. Only WGS84 / UTM (EPSG 326xx north,
 * 327xx south) is supported. Making this a type means a survey can never silently
 * mix coordinate systems, and unsupported ones fail loudly at upload time.
 */
public record Crs(int epsg) {

    public Crs {
        if (!isSupported(epsg)) {
            throw new IllegalArgumentException("Unsupported EPSG:" + epsg
                    + ". Supported: WGS84 UTM north (32601-32660) and south (32701-32760)."
                    + " Kenya: 32636/32736 (zone 36) and 32637/32737 (zone 37).");
        }
    }

    public static boolean isSupported(int epsg) {
        return (epsg >= 32601 && epsg <= 32660) || (epsg >= 32701 && epsg <= 32760);
    }

    public static Crs utm(int zone, boolean south) {
        return new Crs((south ? 32700 : 32600) + zone);
    }

    public int zone() {
        return epsg % 100;
    }

    public boolean south() {
        return epsg >= 32701;
    }

    /** @return {latitude, longitude} in degrees (what web maps and GeoJSON need). */
    public double[] toLatLon(double easting, double northing) {
        return UtmProjection.toLatLon(zone(), south(), easting, northing);
    }

    public String label() {
        return "WGS 84 / UTM zone " + zone() + (south() ? "S" : "N");
    }
}
