package org.rin.report;

import org.rin.admin.dto.PageResult;
import org.rin.agent.dto.ChatResponse;
import org.rin.auth.AuthService;
import org.rin.auth.AuthUser;
import org.rin.report.dto.ReportBookmarkGenerateRequest;
import org.rin.report.dto.ReportBookmarkRequest;
import org.rin.report.dto.ReportBookmarkView;
import org.rin.exception.NotFoundException;
import org.rin.report.entity.ReportBookmarkEntity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;

/**
 * 报表收藏接口：收藏生成结果、分页查看、删除收藏、下载收藏模板，
 * 以及只修改参数、不经过模型直接重新生成报表。
 */
@RestController
@RequestMapping("/api/report/bookmarks")
public class ReportBookmarkController {

    @Autowired
    private ReportBookmarkService bookmarkService;

    /**
     * 收藏一次报表生成结果；模板会做独立快照，删除原会话不影响收藏。
     */
    @PostMapping
    public ReportBookmarkView create(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser user,
            @RequestBody ReportBookmarkRequest request) {
        return bookmarkService.create(user.id(), request);
    }

    /**
     * 当前用户的报表收藏分页列表，支持收藏名称、模板、数据源与收藏时间范围过滤。
     *
     * <p>{@code startDate} / {@code endDate} 使用 {@code yyyy-MM-dd}，结束日期按天包含。</p>
     */
    @GetMapping
    public PageResult<ReportBookmarkView> list(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser user,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "10") int size,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "template", required = false) String template,
            @RequestParam(value = "database", required = false) String database,
            @RequestParam(value = "startDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(value = "endDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return bookmarkService.list(user.id(), page, size, title, template, database,
                startDate, endDate);
    }

    @GetMapping("/{bookmarkId}")
    public ReportBookmarkView detail(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser user,
            @PathVariable Long bookmarkId) {
        return bookmarkService.detail(user.id(), bookmarkId);
    }

    @DeleteMapping("/{bookmarkId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser user,
            @PathVariable Long bookmarkId) {
        bookmarkService.delete(user.id(), bookmarkId);
    }

    /**
     * 重新生成报表：只接收用户修改后的参数值，后端复用收藏的 SQL 计划、
     * 模板快照与数据源直接执行导出，不调用模型。
     */
    @PostMapping("/{bookmarkId}/generate")
    public ChatResponse generate(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser user,
            @PathVariable Long bookmarkId,
            @RequestBody(required = false) ReportBookmarkGenerateRequest request) {
        return bookmarkService.generate(user.id(), bookmarkId, request);
    }

    /**
     * 下载收藏时保存的模板快照。
     */
    @GetMapping("/{bookmarkId}/template")
    public ResponseEntity<Resource> downloadTemplate(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser user,
            @PathVariable Long bookmarkId) {
        ReportBookmarkEntity entity = bookmarkService.require(user.id(), bookmarkId);
        Path path = bookmarkService.resolveTemplatePath(entity);
        if (!Files.isRegularFile(path)) {
            throw new NotFoundException("收藏的模板文件不存在或已过期");
        }
        Resource resource = new FileSystemResource(path);
        String contentType = entity.getTemplateContentType();
        if (contentType == null || contentType.isBlank()) {
            contentType = ReportService.contentType(entity.getTemplateName());
        }
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(entity.getTemplateName(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType))
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(resource);
    }
}
