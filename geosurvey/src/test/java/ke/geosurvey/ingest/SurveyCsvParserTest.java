package ke.geosurvey.ingest;

import ke.geosurvey.domain.FixQuality;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;

import static org.junit.jupiter.api.Assertions.*;

class SurveyCsvParserTest {

    private final SurveyCsvParser parser = new SurveyCsvParser();

    @Test
    void parsesValidRows() throws IOException {
        String csv = """
                Point,Code,Easting,Northing,Elevation,Fix,HRMS
                1,spill,250000.123,9900000.456,1650.250,FIXED,0.011
                2,spill,250010.000,9900000.000,1650.300,4,0.014
                """;
        ParseResult r = parser.parse(new StringReader(csv));

        assertEquals(2, r.points().size());
        assertTrue(r.rejected().isEmpty());
        assertEquals("SPILL", r.points().get(0).code());
        assertEquals(250000.123, r.points().get(0).easting(), 1e-9);
        assertEquals(FixQuality.RTK_FIXED, r.points().get(1).fix());
    }

    @Test
    void headerAliasesAndColumnOrderDoNotMatter() throws IOException {
        String csv = """
                Z,N,E,Name
                1500.5,9800000,240000,P1
                """;
        ParseResult r = parser.parse(new StringReader(csv));

        assertEquals(1, r.points().size());
        assertEquals("P1", r.points().getFirst().id());
        assertEquals(1500.5, r.points().getFirst().elevation(), 1e-9);
        assertEquals(FixQuality.UNKNOWN, r.points().getFirst().fix());
        assertTrue(Double.isNaN(r.points().getFirst().hrms()));
    }

    @Test
    void badRowsAreRejectedButDoNotStopTheFile() throws IOException {
        String csv = """
                id,e,n,z
                1,100,200,10
                2,abc,200,10
                3,100,200
                4,100,200,12
                """;
        ParseResult r = parser.parse(new StringReader(csv));

        assertEquals(2, r.points().size());
        assertEquals(2, r.rejected().size());
        assertEquals(3, r.rejected().get(0).line());
        assertEquals(4, r.rejected().get(1).line());
    }

    @Test
    void blankLinesAreSkipped() throws IOException {
        ParseResult r = parser.parse(new StringReader("id,e,n,z\n1,1,1,1\n\n2,2,2,2\n"));
        assertEquals(2, r.points().size());
    }

    @Test
    void missingRequiredColumnFailsFast() {
        var ex = assertThrows(IllegalArgumentException.class,
                () -> parser.parse(new StringReader("id,e,n\n1,1,1\n")));
        assertTrue(ex.getMessage().contains("elevation"));
    }

    @Test
    void emptyFileFailsFast() {
        assertThrows(IllegalArgumentException.class, () -> parser.parse(new StringReader("")));
    }

    @Test
    void customDelimiterIsSupported() throws IOException {
        ParseResult r = new SurveyCsvParser(';').parse(new StringReader("id;e;n;z\n1;1;2;3\n"));
        assertEquals(1, r.points().size());
    }

    @Test
    void quotedFieldsMayContainDelimitersAndQuotes() throws IOException {
        String csv = "id,code,e,n,z\n\"A,1\",\"PO\"\"ND\",1,2,3\n";
        ParseResult r = parser.parse(new StringReader(csv));
        assertEquals(1, r.points().size());
        assertEquals("A,1", r.points().getFirst().id());
        assertEquals("PO\"ND", r.points().getFirst().code());
    }

    @Test
    void unterminatedQuoteRejectsOnlyThatRow() throws IOException {
        ParseResult r = parser.parse(new StringReader("id,e,n,z\n\"oops,1,2,3\n2,1,2,3\n"));
        assertEquals(1, r.points().size());
        assertEquals(1, r.rejected().size());
    }

    @Test
    void byteOrderMarkFromExcelIsIgnored() throws IOException {
        ParseResult r = parser.parse(new StringReader("\uFEFFid,e,n,z\n1,1,2,3\n"));
        assertEquals(1, r.points().size());
    }

    @Test
    void streamingApiPushesRowsToConsumer() throws IOException {
        int[] ok = {0};
        int[] bad = {0};
        parser.parse(new StringReader("id,e,n,z\n1,1,1,1\nx,y,z,w\n"), row -> {
            switch (row) {
                case RowResult.Ok o -> ok[0]++;
                case RowResult.Rejected r -> bad[0]++;
            }
        });
        assertEquals(1, ok[0]);
        assertEquals(1, bad[0]);
    }
}
