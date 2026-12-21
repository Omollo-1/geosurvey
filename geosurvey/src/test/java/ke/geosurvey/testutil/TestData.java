package ke.geosurvey.testutil;

/**
 * A small survey with deliberate problems, used by service and API tests.
 *
 * Expected outcome (UTM 37S):
 * 22 points stored, 1 rejected row (line 24); issues: PARSE_ERROR, DUPLICATE_ID (21),
 * NOT_RTK_FIXED (7), POOR_PRECISION (20), ELEVATION_OUTLIER (16: 1 m bump, warning only;
 * 19: 85 m blunder, error) = 6 in total (4 errors, 2 warnings).
 * Points 19, 20, 21 and 21 are excluded from measurements, so 18 usable points remain.
 * POND is a 40 x 30 m rectangle (1200 m2, 140 m perimeter); PIPE is 162.16 m long.
 */
public final class TestData {

    public static final String SURVEY_CSV = """
            Point,Code,Easting,Northing,Elevation,Fix,HRMS
            1,POND,250000.000,9900000.000,1650.10,FIXED,0.010
            2,POND,250040.000,9900000.000,1650.12,FIXED,0.012
            3,POND,250040.000,9900030.000,1650.09,FIXED,0.011
            4,POND,250000.000,9900030.000,1650.11,FIXED,0.010
            5,PIPE,250000.000,9900100.000,1655.00,FIXED,0.012
            6,PIPE,250050.000,9900100.000,1652.50,FIXED,0.013
            7,PIPE,250100.000,9900120.000,1649.00,FLOAT,0.025
            8,PIPE,250150.000,9900150.000,1646.20,FIXED,0.012
            9,EMB,250010.000,9900200.000,1651.00,FIXED,0.010
            10,EMB,250020.000,9900200.000,1651.02,FIXED,0.011
            11,EMB,250030.000,9900200.000,1651.01,FIXED,0.012
            12,EMB,250040.000,9900200.000,1651.03,FIXED,0.010
            13,EMB,250050.000,9900200.000,1651.00,FIXED,0.011
            14,EMB,250060.000,9900200.000,1651.02,FIXED,0.012
            15,EMB,250070.000,9900200.000,1651.01,FIXED,0.010
            16,EMB,250080.000,9900200.000,1651.99,FIXED,0.011
            17,EMB,250090.000,9900200.000,1651.00,FIXED,0.012
            18,EMB,250100.000,9900200.000,1651.02,FIXED,0.010
            19,EMB,250110.000,9900200.000,1735.40,FIXED,0.011
            20,EMB,250120.000,9900200.000,1651.01,FIXED,0.200
            21,SPILL,250200.000,9900200.000,1649.50,FIXED,0.010
            21,SPILL,250210.000,9900210.000,1649.40,FIXED,0.010
            22,SPILL,250220.000,9900220.000,abc,FIXED,0.010
            """;

    private TestData() { }
}
