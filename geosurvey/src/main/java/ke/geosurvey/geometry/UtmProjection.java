package ke.geosurvey.geometry;

/**
 * WGS84 / UTM forward and inverse projection (Krüger n-series, 6th order,
 * sub-millimetre accuracy within a zone). Pure Java, no external library.
 *
 * Datum note: this is the WGS84 datum. Data in Arc 1960 (EPSG:21035-21037 etc.)
 * differs by roughly 200 m and must be transformed first.
 */
public final class UtmProjection {

    private static final double A = 6_378_137.0;
    private static final double F = 1.0 / 298.257223563;
    private static final double K0 = 0.9996;
    private static final double FALSE_EASTING = 500_000.0;
    private static final double FALSE_NORTHING_SOUTH = 10_000_000.0;

    private static final double N = F / (2 - F);
    private static final double E = Math.sqrt(F * (2 - F));
    private static final double RECTIFYING_RADIUS;
    private static final double[] ALPHA = new double[7];
    private static final double[] BETA = new double[7];
    private static final double[] DELTA = new double[7];

    static {
        double n2 = N * N, n3 = n2 * N, n4 = n3 * N, n5 = n4 * N, n6 = n5 * N;
        RECTIFYING_RADIUS = A / (1 + N) * (1 + n2 / 4 + n4 / 64 + n6 / 256);

        ALPHA[1] = N / 2 - 2 * n2 / 3 + 5 * n3 / 16 + 41 * n4 / 180 - 127 * n5 / 288 + 7891 * n6 / 37800;
        ALPHA[2] = 13 * n2 / 48 - 3 * n3 / 5 + 557 * n4 / 1440 + 281 * n5 / 630 - 1983433 * n6 / 1935360;
        ALPHA[3] = 61 * n3 / 240 - 103 * n4 / 140 + 15061 * n5 / 26880 + 167603 * n6 / 181440;
        ALPHA[4] = 49561 * n4 / 161280 - 179 * n5 / 168 + 6601661 * n6 / 7257600;
        ALPHA[5] = 34729 * n5 / 80640 - 3418889 * n6 / 1995840;
        ALPHA[6] = 212378941 * n6 / 319334400;

        BETA[1] = N / 2 - 2 * n2 / 3 + 37 * n3 / 96 - n4 / 360 - 81 * n5 / 512 + 96199 * n6 / 604800;
        BETA[2] = n2 / 48 + n3 / 15 - 437 * n4 / 1440 + 46 * n5 / 105 - 1118711 * n6 / 3870720;
        BETA[3] = 17 * n3 / 480 - 37 * n4 / 840 - 209 * n5 / 4480 + 5569 * n6 / 90720;
        BETA[4] = 4397 * n4 / 161280 - 11 * n5 / 504 - 830251 * n6 / 7257600;
        BETA[5] = 4583 * n5 / 161280 - 108847 * n6 / 3991680;
        BETA[6] = 20648693 * n6 / 638668800;

        DELTA[1] = 2 * N - 2 * n2 / 3 - 2 * n3 + 116 * n4 / 45 + 26 * n5 / 45 - 2854 * n6 / 675;
        DELTA[2] = 7 * n2 / 3 - 8 * n3 / 5 - 227 * n4 / 45 + 2704 * n5 / 315 + 2323 * n6 / 945;
        DELTA[3] = 56 * n3 / 15 - 136 * n4 / 35 - 1262 * n5 / 105 + 73814 * n6 / 2835;
        DELTA[4] = 4279 * n4 / 630 - 332 * n5 / 35 - 399572 * n6 / 14175;
        DELTA[5] = 4174 * n5 / 315 - 144838 * n6 / 6237;
        DELTA[6] = 601676 * n6 / 22275;
    }

    private UtmProjection() { }

    /** @return {easting, northing} in metres for a latitude/longitude in degrees. */
    public static double[] toUtm(int zone, boolean south, double latDeg, double lonDeg) {
        requireZone(zone);
        double phi = Math.toRadians(latDeg);
        double dLambda = Math.toRadians(lonDeg - centralMeridian(zone));

        double chi = Math.atan(Math.sinh(asinh(Math.tan(phi)) - E * atanh(E * Math.sin(phi))));
        double xiP = Math.atan(Math.tan(chi) / Math.cos(dLambda));
        double etaP = atanh(Math.cos(chi) * Math.sin(dLambda));

        double xi = xiP;
        double eta = etaP;
        for (int j = 1; j <= 6; j++) {
            xi += ALPHA[j] * Math.sin(2 * j * xiP) * Math.cosh(2 * j * etaP);
            eta += ALPHA[j] * Math.cos(2 * j * xiP) * Math.sinh(2 * j * etaP);
        }
        double easting = FALSE_EASTING + K0 * RECTIFYING_RADIUS * eta;
        double northing = K0 * RECTIFYING_RADIUS * xi + (south ? FALSE_NORTHING_SOUTH : 0);
        return new double[] {easting, northing};
    }

    /** @return {latitude, longitude} in degrees for UTM easting/northing in metres. */
    public static double[] toLatLon(int zone, boolean south, double easting, double northing) {
        requireZone(zone);
        double y = south ? northing - FALSE_NORTHING_SOUTH : northing;
        double xi = y / (K0 * RECTIFYING_RADIUS);
        double eta = (easting - FALSE_EASTING) / (K0 * RECTIFYING_RADIUS);

        double xiP = xi;
        double etaP = eta;
        for (int j = 1; j <= 6; j++) {
            xiP -= BETA[j] * Math.sin(2 * j * xi) * Math.cosh(2 * j * eta);
            etaP -= BETA[j] * Math.cos(2 * j * xi) * Math.sinh(2 * j * eta);
        }
        double chi = Math.asin(Math.sin(xiP) / Math.cosh(etaP));
        double phi = chi;
        for (int j = 1; j <= 6; j++) {
            phi += DELTA[j] * Math.sin(2 * j * chi);
        }
        double lambda = Math.toRadians(centralMeridian(zone)) + Math.atan2(Math.sinh(etaP), Math.cos(xiP));
        return new double[] {Math.toDegrees(phi), Math.toDegrees(lambda)};
    }

    public static double centralMeridian(int zone) {
        return zone * 6.0 - 183.0;
    }

    private static void requireZone(int zone) {
        if (zone < 1 || zone > 60) {
            throw new IllegalArgumentException("UTM zone must be 1..60, got " + zone);
        }
    }

    private static double asinh(double x) {
        return Math.log(x + Math.sqrt(x * x + 1));
    }

    private static double atanh(double x) {
        return 0.5 * Math.log((1 + x) / (1 - x));
    }
}
