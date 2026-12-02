package io.rcagent.alias;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** Persistence adapter only; callers consume DomainService, never this mapper. */
@Mapper
public interface DomainMapper {
    Optional<Domain> find(@Param("id") String id);

    int insert(@Param("row") Domain row);

    int update(@Param("row") Domain row);

    int delete(@Param("id") String id);

    boolean hasAliases(@Param("id") String id);

    List<Domain> list();
}
