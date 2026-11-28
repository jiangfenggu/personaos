package com.personaos.infra;

import java.sql.*;
import java.util.UUID;
import org.apache.ibatis.type.*;

/** PostgreSQL 原生 UUID 与 Java UUID 的显式映射；字符串绑定会让真实数据库拒绝 UUID 列。 */
@MappedTypes(UUID.class)
public class UuidTypeHandler extends BaseTypeHandler<UUID> {
  @Override
  public void setNonNullParameter(PreparedStatement ps, int index, UUID value, JdbcType type)
      throws SQLException {
    ps.setObject(index, value);
  }

  @Override
  public UUID getNullableResult(ResultSet rs, String column) throws SQLException {
    return rs.getObject(column, UUID.class);
  }

  @Override
  public UUID getNullableResult(ResultSet rs, int column) throws SQLException {
    return rs.getObject(column, UUID.class);
  }

  @Override
  public UUID getNullableResult(CallableStatement cs, int column) throws SQLException {
    return cs.getObject(column, UUID.class);
  }
}
