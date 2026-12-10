package org.rin.schedule;

import org.rin.config.AgentProperties;
import org.rin.exception.BadRequestException;
import org.rin.exception.NotFoundException;
import org.rin.schedule.entity.ReportScheduleEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.UUID;

/**
 * 定时任务的模板快照存储。
 *
 * <p>创建任务时把模板文件复制到存储根目录的 {@code schedules} 子目录，
 * 使任务与原报表会话解耦：删除会话或模板不会影响已创建的定时任务。</p>
 */
@Component
public class ReportScheduleStore {

    private static final Logger log = LoggerFactory.getLogger(ReportScheduleStore.class);
    private static final String SCHEDULE_DIR = "schedules";

    @Autowired
    private AgentProperties properties;

    public String saveTemplate(String templateName, byte[] content) {
        Path root = scheduleRoot();
        String extension = extension(templateName);
        String storedName = UUID.randomUUID().toString().replace("-", "") + extension;
        Path target = root.resolve(storedName).normalize();
        if (!target.startsWith(root)) {
            throw new BadRequestException("非法的定时任务模板存储路径");
        }
        try {
            Files.write(target, content, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (IOException e) {
            log.error("写入定时任务模板快照失败: path={}", target, e);
            throw new BadRequestException("保存定时任务模板失败：" + e.getMessage());
        }
        return storedName;
    }

    public byte[] read(ReportScheduleEntity entity) {
        Path path = resolvePath(entity);
        try {
            return Files.readAllBytes(path);
        } catch (IOException e) {
            log.warn("读取定时任务模板快照失败: scheduleId={}, path={}", entity.getId(), path, e);
            throw new NotFoundException("定时任务的模板文件不存在或已损坏");
        }
    }

    public Path resolvePath(ReportScheduleEntity entity) {
        if (entity == null || !StringUtils.hasText(entity.getTemplateStoredName())) {
            throw new NotFoundException("定时任务的模板文件不存在");
        }
        Path root = scheduleRoot();
        Path path = root.resolve(entity.getTemplateStoredName()).normalize();
        if (!path.startsWith(root)) {
            throw new NotFoundException("定时任务的模板文件不存在");
        }
        return path;
    }

    public void deleteTemplate(ReportScheduleEntity entity) {
        if (entity == null) {
            return;
        }
        try {
            Files.deleteIfExists(resolvePath(entity));
        } catch (NotFoundException e) {
            log.debug("定时任务模板快照已不存在，跳过清理: scheduleId={}", entity.getId());
        } catch (IOException e) {
            log.warn("删除定时任务模板快照失败: scheduleId={}, error={}",
                    entity.getId(), e.getMessage());
        }
    }

    private Path scheduleRoot() {
        String configured = properties.getReport().getStorageDir();
        Path root = Paths.get(StringUtils.hasText(configured) ? configured : "./data/reports")
                .toAbsolutePath().normalize()
                .resolve(SCHEDULE_DIR);
        try {
            Files.createDirectories(root);
        } catch (IOException e) {
            log.error("无法创建定时任务模板存储目录: {}", root, e);
            throw new IllegalStateException("无法创建定时任务模板存储目录: " + root, e);
        }
        return root;
    }

    private String extension(String fileName) {
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        return lower.endsWith(".xls") ? ".xls" : ".xlsx";
    }
}
