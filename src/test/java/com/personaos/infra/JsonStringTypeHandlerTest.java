package com.personaos.infra;

import org.junit.jupiter.api.Test;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Types;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 验证 JSONB 路径的 Java 类型与 JDBC 绑定，覆盖旧处理器不能处理的 JSON 数组。 */
class JsonStringTypeHandlerTest {
    private final JsonStringTypeHandler handler = new JsonStringTypeHandler();

    @Test
    void arrayUsesJsonbBindingAndReadsBackAsString() throws Exception {
        var statement = mock(PreparedStatement.class);
        handler.setNonNullParameter(statement, 1, "[\"draft\",\"publish\"]", null);
        verify(statement).setObject(1, "[\"draft\",\"publish\"]", Types.OTHER);
        var rows = mock(ResultSet.class);
        when(rows.getString("execution_path")).thenReturn("[\"draft\", \"publish\"]");
        assertEquals("[\"draft\",\"publish\"]", handler.getNullableResult(rows, "execution_path"));
    }

    @Test
    void plainDescriptionsAreQuotedAndNullRemainsNull() throws Exception {
        assertEquals("\"draft -> publish\"", JsonStringTypeHandler.databaseJson("draft -> publish"));
        assertEquals("\"\"", JsonStringTypeHandler.databaseJson(""));
        assertEquals("\"  \"", JsonStringTypeHandler.databaseJson("  "));
        var rows = mock(ResultSet.class);
        when(rows.getString(1)).thenReturn("\"draft -> publish\"", null);
        assertEquals("draft -> publish", handler.getNullableResult(rows, 1));
        assertNull(handler.getNullableResult(rows, 1));
    }

    @Test
    void pathComparisonPreservesArrayOrderButAllowsJsonFormatting() {
        assertTrue(JsonStringTypeHandler.sameValue("[{\"a\":1,\"b\":2}]", "[ {\"b\":2,\"a\":1} ]"));
        assertFalse(JsonStringTypeHandler.sameValue("[1,2]", "[2,1]"));
        assertFalse(JsonStringTypeHandler.sameValue(null, "null"));
    }
}
