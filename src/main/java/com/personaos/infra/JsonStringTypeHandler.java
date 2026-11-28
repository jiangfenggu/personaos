package com.personaos.infra;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;

/**
 * 将字符串形式的 JSON 路径写入 PostgreSQL JSONB，并按原 Java String 契约读回。
 * 数组、对象保留结构，普通路径描述编码为 JSON 字符串，不能使用只接受 Map 的处理器。
 */
public class JsonStringTypeHandler extends BaseTypeHandler<String> {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    /**
     * 返回可用于 JSONB 写入或参数比较的 JSON；普通描述会被安全转义。
     * @param value JSON 路径或普通描述
     * @return 合法 JSON 字符串，输入为 null 时返回 null
     */
    public static String databaseJson(String value) {
        if (value == null) return null;
        try {
            JsonNode node = JSON.readTree(value);
            if (node != null && !node.isMissingNode()) return node.toString();
        } catch (JsonProcessingException ignored) {
            // 既有调用方也允许普通路径描述，这类值应存成 JSON 字符串。
        }
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Cannot encode execution path", e);
        }
    }

    /**
     * 按 JSON 结构核对路径，允许数据库返回不同的空白和对象键顺序。
     * @param first 待核对路径
     * @param second 已批准路径
     * @return 两者都非空且 JSON 值相同时为 true
     */
    public static boolean sameValue(String first, String second) {
        if (first == null || second == null) return false;
        try {
            return JSON.readTree(databaseJson(first)).equals(JSON.readTree(databaseJson(second)));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Cannot compare execution paths", e);
        }
    }

    /** {@inheritDoc} */
    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, String parameter, JdbcType jdbcType) throws SQLException {
        ps.setObject(i, databaseJson(parameter), Types.OTHER);
    }

    /** {@inheritDoc} */
    @Override
    public String getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return decode(rs.getString(columnName));
    }

    /** {@inheritDoc} */
    @Override
    public String getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return decode(rs.getString(columnIndex));
    }

    /** {@inheritDoc} */
    @Override
    public String getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return decode(cs.getString(columnIndex));
    }

    private String decode(String value) throws SQLException {
        if (value == null) return null;
        try {
            JsonNode node = JSON.readTree(value);
            return node.isTextual() ? node.textValue() : node.toString();
        } catch (JsonProcessingException e) {
            throw new SQLException("Invalid execution path JSON", e);
        }
    }
}
