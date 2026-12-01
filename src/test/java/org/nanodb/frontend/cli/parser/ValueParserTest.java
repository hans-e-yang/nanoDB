package org.nanodb.frontend.cli.parser;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.nanodb.internal.condition.*;
import org.nanodb.internal.primitives.*;
import org.nanodb.utils.Pair;
import org.nanodb.cli.parser.ValueParser;

import java.text.ParseException;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for ValueParser class
 * Tests parsing of string values to typed values according to schema
 */
public class ValueParserTest {
    private StructType testSchema;

    @BeforeEach
    public void setUp() {
        List<Pair<String, DataType<?>>> fields = new ArrayList<>();
        fields.add(new Pair<>("id", new Int32Type()));
        fields.add(new Pair<>("name", new VarCharType(50)));
        fields.add(new Pair<>("email", new VarCharType(100)));
        fields.add(new Pair<>("age", new Int32Type()));
        fields.add(new Pair<>("birthdate", new DateType()));
        testSchema = new StructType(fields);
    }

    // ==================== parseValue() tests ====================

    @Test
    public void testParseValue_Integer_Valid() throws ParseException {
        Object result = ValueParser.parseValue("42", new Int32Type());
        assertEquals(42, result);
        assertTrue(result instanceof Integer);
    }

    @Test
    public void testParseValue_Integer_WithSpaces() throws ParseException {
        Object result = ValueParser.parseValue("  123  ", new Int32Type());
        assertEquals(123, result);
    }

    @Test
    public void testParseValue_Integer_Invalid() {
        assertThrows(ParseException.class, () -> {
            ValueParser.parseValue("not-a-number", new Int32Type());
        });
    }

    @Test
    public void testParseValue_Integer_Negative() throws ParseException {
        Object result = ValueParser.parseValue("-99", new Int32Type());
        assertEquals(-99, result);
    }

    @Test
    public void testParseValue_VarChar() throws ParseException {
        Object result = ValueParser.parseValue("Hello World", new VarCharType(50));
        assertEquals("Hello World", result);
        assertTrue(result instanceof String);
    }

    @Test
    public void testParseValue_VarChar_WithSpaces() throws ParseException {
        Object result = ValueParser.parseValue("  test  ", new VarCharType(20));
        assertEquals("test", result); // Trimmed
    }

    @Test
    public void testParseValue_Date_YearMonthDay() throws ParseException {
        Object result = ValueParser.parseValue("2025-11-13", new DateType());
        assertNotNull(result);
        assertTrue(result instanceof Date);
    }

    @Test
    public void testParseValue_Date_YearMonthDaySlash() throws ParseException {
        Object result = ValueParser.parseValue("2025/11/13", new DateType());
        assertNotNull(result);
        assertTrue(result instanceof Date);
    }

    @Test
    public void testParseValue_Date_DayMonthYear() throws ParseException {
        Object result = ValueParser.parseValue("13-11-2025", new DateType());
        assertNotNull(result);
        assertTrue(result instanceof Date);
    }

    @Test
    public void testParseValue_Date_Invalid() {
        assertThrows(ParseException.class, () -> {
            ValueParser.parseValue("not-a-date", new DateType());
        });
    }

    @Test
    public void testParseValue_Null() throws ParseException {
        Object result = ValueParser.parseValue(null, new Int32Type());
        assertNull(result);
    }

    @Test
    public void testParseValue_UnsupportedType() {
        // BooleanType isn't handled explicitly; expect ParseException
        assertThrows(ParseException.class, () -> ValueParser.parseValue("true", new BooleanType()));
    }

    @Test
    public void testParseValue_Date_WithSpacesTrimmed() throws ParseException {
        Object result = ValueParser.parseValue(" 2025-11-13 ", new DateType());
        assertNotNull(result);
        assertTrue(result instanceof Date);
    }

    // ==================== parseValues() tests ====================

    @Test
    public void testParseValues_Success() throws ParseException {
        Map<String, String> input = new HashMap<>();
        input.put("id", "1");
        input.put("name", "Alice");
        input.put("age", "30");

        Map<String, Object> result = ValueParser.parseValues(input, testSchema);

        assertEquals(3, result.size());
        assertEquals(1, result.get("id"));
        assertEquals("Alice", result.get("name"));
        assertEquals(30, result.get("age"));
    }

    @Test
    public void testParseValues_MultipleTypes() throws ParseException {
        Map<String, String> input = new HashMap<>();
        input.put("id", "100");
        input.put("name", "Bob");
        input.put("email", "bob@example.com");
        input.put("age", "25");
        input.put("birthdate", "2000-01-15");

        Map<String, Object> result = ValueParser.parseValues(input, testSchema);

        assertEquals(5, result.size());
        assertTrue(result.get("id") instanceof Integer);
        assertTrue(result.get("name") instanceof String);
        assertTrue(result.get("email") instanceof String);
        assertTrue(result.get("age") instanceof Integer);
        assertTrue(result.get("birthdate") instanceof Date);
    }

    @Test
    public void testParseValues_NullSchema() {
        Map<String, String> input = new HashMap<>();
        input.put("id", "1");

        assertThrows(ParseException.class, () -> {
            ValueParser.parseValues(input, null);
        });
    }

    @Test
    public void testParseValues_ColumnNotInSchema() {
        Map<String, String> input = new HashMap<>();
        input.put("invalidColumn", "value");

        assertThrows(ParseException.class, () -> {
            ValueParser.parseValues(input, testSchema);
        });
    }

    @Test
    public void testParseValues_InvalidType() {
        Map<String, String> input = new HashMap<>();
        input.put("age", "not-a-number");

        assertThrows(ParseException.class, () -> {
            ValueParser.parseValues(input, testSchema);
        });
    }

    @Test
    public void testParseValues_EmptyMap() throws ParseException {
        Map<String, String> input = new HashMap<>();
        Map<String, Object> result = ValueParser.parseValues(input, testSchema);
        
        assertEquals(0, result.size());
    }

    @Test
    public void testParseValues_NullValueInMap() throws ParseException {
        Map<String, String> input = new HashMap<>();
        input.put("name", null); // Should parse to null
        Map<String, Object> result = ValueParser.parseValues(input, testSchema);
        assertTrue(result.containsKey("name"));
        assertNull(result.get("name"));
    }

    @Test
    public void testParseValues_UnsupportedSchemaType() {
        // Build a schema with a BooleanType to trigger unsupported branch
        List<Pair<String, DataType<?>>> fields = new ArrayList<>();
        fields.add(new Pair<>("flag", new BooleanType()));
        StructType schema = new StructType(fields);
        Map<String, String> input = new HashMap<>();
        input.put("flag", "true");
        assertThrows(ParseException.class, () -> ValueParser.parseValues(input, schema));
    }

    // ==================== parseConditionValues() tests ====================

    @Test
    public void testParseConditionValues_SimpleComparison() throws ParseException {
        Condition.Comparison condition = new Condition.Comparison("age", ComparisonOperation.GREATER_THAN, "18");
        
        Condition parsed = ValueParser.parseConditionValues(condition, testSchema);
        
        assertNotNull(parsed);
        assertTrue(parsed instanceof Condition.Comparison);
        Condition.Comparison parsedComp = (Condition.Comparison) parsed;
        assertEquals(18, parsedComp.value());
        assertTrue(parsedComp.value() instanceof Integer);
    }

    @Test
    public void testParseConditionValues_StringComparison() throws ParseException {
        Condition.Comparison condition = new Condition.Comparison("name", ComparisonOperation.EQUAL, "Alice");
        
        Condition parsed = ValueParser.parseConditionValues(condition, testSchema);
        
        assertTrue(parsed instanceof Condition.Comparison);
        Condition.Comparison parsedComp = (Condition.Comparison) parsed;
        assertEquals("Alice", parsedComp.value());
        assertTrue(parsedComp.value() instanceof String);
    }

    @Test
    public void testParseConditionValues_AndCondition() throws ParseException {
        Condition.Comparison left = new Condition.Comparison("age", ComparisonOperation.GREATER_THAN, "18");
        Condition.Comparison right = new Condition.Comparison("id", ComparisonOperation.EQUAL, "5");
        Condition.And andCondition = new Condition.And(left, right);
        
        Condition parsed = ValueParser.parseConditionValues(andCondition, testSchema);
        
        assertTrue(parsed instanceof Condition.And);
        Condition.And parsedAnd = (Condition.And) parsed;
        Condition.Comparison parsedLeft = (Condition.Comparison) parsedAnd.left();
        Condition.Comparison parsedRight = (Condition.Comparison) parsedAnd.right();
        assertEquals(18, parsedLeft.value());
        assertEquals(5, parsedRight.value());
    }

    @Test
    public void testParseConditionValues_OrCondition() throws ParseException {
        Condition.Comparison left = new Condition.Comparison("age", ComparisonOperation.LESS_THAN, "65");
        Condition.Comparison right = new Condition.Comparison("name", ComparisonOperation.EQUAL, "Admin");
        Condition.Or orCondition = new Condition.Or(left, right);
        
        Condition parsed = ValueParser.parseConditionValues(orCondition, testSchema);
        
        assertTrue(parsed instanceof Condition.Or);
        Condition.Or parsedOr = (Condition.Or) parsed;
        Condition.Comparison parsedLeft = (Condition.Comparison) parsedOr.left();
        Condition.Comparison parsedRight = (Condition.Comparison) parsedOr.right();
        assertEquals(65, parsedLeft.value());
        assertEquals("Admin", parsedRight.value());
    }

    @Test
    public void testParseConditionValues_NestedConditions() throws ParseException {
        // (age > 18 AND id = 5) OR name = 'Alice'
        Condition.Comparison cond1 = new Condition.Comparison("age", ComparisonOperation.GREATER_THAN, "18");
        Condition.Comparison cond2 = new Condition.Comparison("id", ComparisonOperation.EQUAL, "5");
        Condition.Comparison cond3 = new Condition.Comparison("name", ComparisonOperation.EQUAL, "Alice");
        
        Condition.And andCond = new Condition.And(cond1, cond2);
        Condition.Or orCond = new Condition.Or(andCond, cond3);
        
        Condition parsed = ValueParser.parseConditionValues(orCond, testSchema);
        
        assertTrue(parsed instanceof Condition.Or);
        Condition.Or parsedOr = (Condition.Or) parsed;
        Condition.And parsedAnd = (Condition.And) parsedOr.left();
        Condition.Comparison parsedCond1 = (Condition.Comparison) parsedAnd.left();
        Condition.Comparison parsedCond2 = (Condition.Comparison) parsedAnd.right();
        Condition.Comparison parsedCond3 = (Condition.Comparison) parsedOr.right();
        
        assertEquals(18, parsedCond1.value());
        assertEquals(5, parsedCond2.value());
        assertEquals("Alice", parsedCond3.value());
    }

    @Test
    public void testParseConditionValues_NullCondition() throws ParseException {
        // Should return null
        Condition result = ValueParser.parseConditionValues(null, testSchema);
        assertNull(result);
    }

    @Test
    public void testParseConditionValues_InvalidColumn() {
        Condition.Comparison condition = new Condition.Comparison("invalidColumn", ComparisonOperation.EQUAL, "value");
        
        assertThrows(ParseException.class, () -> {
            ValueParser.parseConditionValues(condition, testSchema);
        });
    }

    @Test
    public void testParseConditionValues_InvalidType() {
        Condition.Comparison condition = new Condition.Comparison("age", ComparisonOperation.EQUAL, "not-a-number");
        
        assertThrows(ParseException.class, () -> {
            ValueParser.parseConditionValues(condition, testSchema);
        });
    }

    @Test
    public void testParseConditionValues_NumericValueAlreadyParsed() throws ParseException {
        // value provided as Integer not String; should be re-parsed via toString
        Condition.Comparison condition = new Condition.Comparison("age", ComparisonOperation.EQUAL, 123); // Integer instance
        Condition parsed = ValueParser.parseConditionValues(condition, testSchema);
        assertTrue(parsed instanceof Condition.Comparison);
        Condition.Comparison parsedComp = (Condition.Comparison) parsed;
        assertEquals(123, parsedComp.value());
        assertTrue(parsedComp.value() instanceof Integer);
    }

    @Test
    public void testParseConditionValues_DateComparison() throws ParseException {
        Condition.Comparison condition = new Condition.Comparison("birthdate", ComparisonOperation.GREATER_THAN, "2000-01-01");
        
        Condition parsed = ValueParser.parseConditionValues(condition, testSchema);
        
        assertTrue(parsed instanceof Condition.Comparison);
        Condition.Comparison parsedComp = (Condition.Comparison) parsed;
        assertTrue(parsedComp.value() instanceof Date);
    }

    @Test
    public void testParseConditionValues_ComplexNesting() throws ParseException {
        // ((age > 18 AND age < 65) AND name = 'Alice') OR id = 999
        Condition.Comparison ageLower = new Condition.Comparison("age", ComparisonOperation.GREATER_THAN, "18");
        Condition.Comparison ageUpper = new Condition.Comparison("age", ComparisonOperation.LESS_THAN, "65");
        Condition.Comparison nameCheck = new Condition.Comparison("name", ComparisonOperation.EQUAL, "Alice");
        Condition.Comparison idCheck = new Condition.Comparison("id", ComparisonOperation.EQUAL, "999");
        
        Condition.And ageRange = new Condition.And(ageLower, ageUpper);
        Condition.And ageAndName = new Condition.And(ageRange, nameCheck);
        Condition.Or finalCond = new Condition.Or(ageAndName, idCheck);
        
        Condition parsed = ValueParser.parseConditionValues(finalCond, testSchema);
        
        assertTrue(parsed instanceof Condition.Or);
        Condition.Or parsedOr = (Condition.Or) parsed;
        Condition.And parsedAgeAndName = (Condition.And) parsedOr.left();
        Condition.And parsedAgeRange = (Condition.And) parsedAgeAndName.left();
        Condition.Comparison parsedAgeLower = (Condition.Comparison) parsedAgeRange.left();
        Condition.Comparison parsedAgeUpper = (Condition.Comparison) parsedAgeRange.right();
        Condition.Comparison parsedNameCheck = (Condition.Comparison) parsedAgeAndName.right();
        Condition.Comparison parsedIdCheck = (Condition.Comparison) parsedOr.right();
        
        assertEquals(18, parsedAgeLower.value());
        assertEquals(65, parsedAgeUpper.value());
        assertEquals("Alice", parsedNameCheck.value());
        assertEquals(999, parsedIdCheck.value());
    }
}
