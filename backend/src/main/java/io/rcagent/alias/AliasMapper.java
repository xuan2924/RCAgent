package io.rcagent.alias;

import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** Persistence adapter only; callers consume ServiceAliasService, never this mapper. */
@Mapper
public interface AliasMapper {
    List<ServiceAlias> findAll(@Param("aliases") Collection<String> aliases);

    int insert(@Param("row") ServiceAlias row, @Param("actor") String actor);

    int update(@Param("row") ServiceAlias row, @Param("actor") String actor);

    int delete(
            @Param("alias") String alias,
            @Param("sourceSystem") String sourceSystem,
            @Param("domainId") String domainId);

    List<ServiceAlias> list(
            @Param("domainId") String domainId, @Param("sourceSystem") String sourceSystem);
}
