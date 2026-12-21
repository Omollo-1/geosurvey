package ke.geosurvey.json;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JsonTest {

    @Test
    void writesObjectsArraysAndScalars() {
        String s = Json.write(Json.obj("a", 1, "b", java.util.Arrays.asList("x", true, null), "c", 2.5));
        assertEquals("{\"a\":1,\"b\":[\"x\",true,null],\"c\":2.5}", s);
    }

    @Test
    void integralDoublesPrintWithoutDecimalPoint() {
        assertEquals("42", Json.write(42.0));
        assertEquals("-7", Json.write(-7.0));
    }

    @Test
    void nanAndInfinityBecomeNullBecauseJsonHasNoSuchValues() {
        assertEquals("null", Json.write(Double.NaN));
        assertEquals("null", Json.write(Double.POSITIVE_INFINITY));
    }

    @Test
    void stringsAreEscaped() {
        assertEquals("\"a\\\"b\\\\c\\n\\u0001\"", Json.write("a\"b\\c\n\u0001"));
    }

    @Test
    void parsesNestedDocument() {
        Map<String, Object> m = Json.parseObject(
                " { \"name\": \"x\", \"n\": -1.5e2, \"list\": [1, 2, {\"k\": null}], \"ok\": true } ");
        assertEquals("x", m.get("name"));
        assertEquals(-150.0, (Double) m.get("n"), 1e-9);
        assertEquals(true, m.get("ok"));
        List<?> list = (List<?>) m.get("list");
        assertEquals(3, list.size());
        assertNull(((Map<?, ?>) list.get(2)).get("k"));
    }

    @Test
    void parsesEscapesIncludingUnicode() {
        assertEquals("A\n\"é", Json.parse("\"\\u0041\\n\\\"\\u00e9\""));
    }

    @Test
    void roundTripPreservesData() {
        Map<String, Object> original = Json.obj("s", "q\"uote", "n", 3.25, "l", List.of(1.0, 2.0));
        assertEquals(Json.write(original), Json.write(Json.parse(Json.write(original))));
    }

    @Test
    void rejectsMalformedInput() {
        for (String bad : new String[] {"", "{", "[1,]", "{\"a\":}", "{'a':1}", "tru", "\"abc", "1 2", "{\"a\" 1}",
                "\"\\x\"", "[1 2]", "nul"}) {
            assertThrows(IllegalArgumentException.class, () -> Json.parse(bad), "should reject: " + bad);
        }
    }

    @Test
    void rejectsControlCharactersInsideStrings() {
        assertThrows(IllegalArgumentException.class, () -> Json.parse("\"a\nb\""));
    }

    @Test
    void deepNestingIsRefusedInsteadOfOverflowingTheStack() {
        String deep = "[".repeat(5000) + "]".repeat(5000);
        assertThrows(IllegalArgumentException.class, () -> Json.parse(deep));
    }

    @Test
    void parseObjectRequiresAnObject() {
        assertThrows(IllegalArgumentException.class, () -> Json.parseObject("[1]"));
    }

    @Test
    void oddNumberOfObjArgumentsIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> Json.obj("a"));
    }
}
