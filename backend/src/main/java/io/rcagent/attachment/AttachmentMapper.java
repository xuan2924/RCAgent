package io.rcagent.attachment;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Mapper
public interface AttachmentMapper {
    record Row(
            UUID id,
            String filename,
            String mediaType,
            int byteLength,
            String uploadedBy,
            Instant uploadedAt) {}

    int insert(
            @Param("id") UUID id,
            @Param("task") UUID task,
            @Param("filename") String filename,
            @Param("mediaType") String mediaType,
            @Param("byteLength") int byteLength,
            @Param("content") String content,
            @Param("uploadedBy") String uploadedBy);

    List<Row> list(@Param("task") UUID task);

    Optional<String> content(@Param("task") UUID task, @Param("filename") String filename);

    int count(@Param("task") UUID task);

    Optional<String> status(@Param("task") UUID task);
}
