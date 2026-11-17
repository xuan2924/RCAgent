package io.rcagent.alert;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.apache.ibatis.type.JdbcType;
import org.junit.jupiter.api.Test;

import java.sql.*;
import java.time.Instant;

class AlertInstantTypeHandlerTest {
    private final AlertInstantTypeHandler handler = new AlertInstantTypeHandler();

    @Test
    void sourceNanosecondsArePreservedInBothJdbcDirections() throws Exception {
        Instant source = Instant.parse("2026-01-01T00:00:00.123456789Z");
        PreparedStatement statement = mock(PreparedStatement.class);
        handler.setNonNullParameter(statement, 1, source, JdbcType.BIGINT);
        verify(statement).setLong(1, 1767225600123456789L);
        ResultSet rows = mock(ResultSet.class);
        when(rows.getLong("starts_at_nanos")).thenReturn(1767225600123456789L);
        assertThat(handler.getNullableResult(rows, "starts_at_nanos")).isEqualTo(source);
    }

    @Test
    void sqlNullNeverBecomesAnInventedEpoch() throws Exception {
        ResultSet rows = mock(ResultSet.class);
        when(rows.wasNull()).thenReturn(true);
        assertThat(handler.getNullableResult(rows, "ends_at_nanos")).isNull();
        assertThat(handler.getNullableResult(rows, 1)).isNull();
        CallableStatement call = mock(CallableStatement.class);
        when(call.wasNull()).thenReturn(true);
        assertThat(handler.getNullableResult(call, 1)).isNull();
    }

    @Test
    void anActualZeroRetainsTheEpoch() throws Exception {
        ResultSet rows = mock(ResultSet.class);
        assertThat(handler.getNullableResult(rows, "starts_at_nanos")).isEqualTo(Instant.EPOCH);
    }
}
