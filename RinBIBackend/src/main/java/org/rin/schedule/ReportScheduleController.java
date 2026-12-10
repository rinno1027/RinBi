package org.rin.schedule;

import org.rin.admin.dto.PageResult;
import org.rin.auth.AuthService;
import org.rin.auth.AuthUser;
import org.rin.exception.NotFoundException;
import org.rin.report.ReportService;
import org.rin.report.entity.ReportFileEntity;
import org.rin.schedule.dto.ReportScheduleCreateRequest;
import org.rin.schedule.dto.ReportScheduleRecordView;
import org.rin.schedule.dto.ReportScheduleUpdateRequest;
import org.rin.schedule.dto.ReportScheduleView;
import org.rin.schedule.entity.ReportScheduleEntity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 报表定时任务接口：创建、分页查询、修改执行时间、暂停/恢复、删除、
 * 立即生成、查看执行历史与下载生成文件。
 *
 * <p>普通用户只能操作自己的任务；管理员可以查看和操作全部用户的任务。</p>
 */
@RestController
@RequestMapping("/api/report/schedules")
public class ReportScheduleController {

    @Autowired
    private ReportScheduleService scheduleService;

    @Autowired
    private ReportService reportService;

    @PostMapping
    public ReportScheduleView create(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser actor,
            @RequestBody(required = false) ReportScheduleCreateRequest request) {
        return scheduleService.create(actor, request);
    }

    @GetMapping
    public PageResult<ReportScheduleView> list(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser actor,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "10") int size,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "status", required = false) String status) {
        return scheduleService.list(actor, page, size, keyword, status);
    }

    @GetMapping("/{scheduleId}")
    public ReportScheduleView detail(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser actor,
            @PathVariable Long scheduleId) {
        return scheduleService.detail(actor, scheduleId);
    }

    @GetMapping("/{scheduleId}/records")
    public PageResult<ReportScheduleRecordView> records(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser actor,
            @PathVariable Long scheduleId,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "10") int size) {
        return scheduleService.records(actor, scheduleId, page, size);
    }

    @PutMapping("/{scheduleId}/cron")
    public ReportScheduleView updateCron(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser actor,
            @PathVariable Long scheduleId,
            @RequestBody(required = false) ReportScheduleUpdateRequest request) {
        return scheduleService.updateCron(actor, scheduleId, request);
    }

    @PostMapping("/{scheduleId}/pause")
    public ReportScheduleView pause(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser actor,
            @PathVariable Long scheduleId) {
        return scheduleService.pause(actor, scheduleId);
    }

    @PostMapping("/{scheduleId}/resume")
    public ReportScheduleView resume(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser actor,
            @PathVariable Long scheduleId) {
        return scheduleService.resume(actor, scheduleId);
    }

    /**
     * 立即生成一次；返回本次执行记录，前端可直接下载生成文件。
     */
    @PostMapping("/{scheduleId}/run")
    public ReportScheduleRecordView runNow(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser actor,
            @PathVariable Long scheduleId) {
        return scheduleService.runNow(actor, scheduleId);
    }

    @DeleteMapping("/{scheduleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser actor,
            @PathVariable Long scheduleId) {
        scheduleService.delete(actor, scheduleId);
    }

    /**
     * 下载任务保存的模板快照。
     */
    @GetMapping("/{scheduleId}/template")
    public ResponseEntity<Resource> downloadTemplate(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser actor,
            @PathVariable Long scheduleId) {
        ReportScheduleEntity entity = scheduleService.requireSchedule(actor, scheduleId);
        Path path = scheduleService.resolveTemplatePath(actor, scheduleId);
        if (!Files.isRegularFile(path)) {
            throw new NotFoundException("定时任务的模板文件不存在或已过期");
        }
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
                .body(new FileSystemResource(path));
    }

    /**
     * 下载某次执行生成的报表文件；仅任务所属用户或管理员可访问。
     */
    @GetMapping("/{scheduleId}/records/{recordId}/file")
    public ResponseEntity<Resource> downloadRecordFile(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser actor,
            @PathVariable Long scheduleId,
            @PathVariable Long recordId) {
        ReportFileEntity entity = scheduleService.requireRecordFile(actor, scheduleId, recordId);
        Path path = reportService.resolveStoredPath(entity);
        if (!Files.isRegularFile(path)) {
            throw new NotFoundException("报表文件不存在或已过期");
        }
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(entity.getFileName(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(ReportService.contentType(entity.getFileName())))
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(new FileSystemResource(path));
    }
}

