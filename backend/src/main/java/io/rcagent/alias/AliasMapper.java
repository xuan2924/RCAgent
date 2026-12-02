package io.rcagent.alias;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** Persistence adapter only; callers consume ServiceAliasService, never this mapper. */
@Mapper
public interface AliasMapper {
    Optional<ServiceAlias> find(@Param("alias") String alias);

    int insert(@Param("row") ServiceAlias row, @Param("actor") String actor);

    int update(@Param("row") ServiceAlias row, @Param("actor") String actor);

    int delete(@Param("alias") String alias);

    List<ServiceAlias> list(@Param("domainId") String domainId);
}
