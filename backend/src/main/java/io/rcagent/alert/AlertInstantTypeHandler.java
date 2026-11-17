package io.rcagent.alert;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.sql.*;
import java.time.Instant;

/** Explicit XML handler for alert source instants only; never replaces task timestamp handlers. */
public class AlertInstantTypeHandler extends BaseTypeHandler<Instant> {
    @Override
    public void setNonNullParameter(
            PreparedStatement statement, int index, Instant value, JdbcType jdbcType)
            throws SQLException {
        statement.setLong(
                index,
                Math.addExact(
                        Math.multiplyExact(value.getEpochSecond(), 1_000_000_000L),
                        value.getNano()));
    }

    @Override
    public Instant getNullableResult(ResultSet rows, String column) throws SQLException {
        long nanos = rows.getLong(column);
        return rows.wasNull() ? null : Instant.ofEpochSecond(0, nanos);
    }

    @Override
    public Instant getNullableResult(ResultSet rows, int column) throws SQLException {
        long nanos = rows.getLong(column);
        return rows.wasNull() ? null : Instant.ofEpochSecond(0, nanos);
    }

    @Override
    public Instant getNullableResult(CallableStatement statement, int column) throws SQLException {
        long nanos = statement.getLong(column);
        return statement.wasNull() ? null : Instant.ofEpochSecond(0, nanos);
    }
}
