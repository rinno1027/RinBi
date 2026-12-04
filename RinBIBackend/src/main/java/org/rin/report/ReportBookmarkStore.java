package org.rin.report;

import org.rin.config.AgentProperties;
import org.rin.exception.BadRequestException;
import org.rin.exception.NotFoundException;
import org.rin.report.entity.ReportBookmarkEntity;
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
 * 报表收藏的模板快照存储。
 *
 * <p>收藏时把模板文件复制到存储根目录的 {@code bookmarks} 子目录，使收藏与
 * 原报表会话解耦：删除会话/模板不会影响已收藏报表，仍可继续重新生成。</p>
 */
@Component
public class ReportBookmarkStore {

    private static final Logger log = LoggerFactory.getLogger(ReportBookmarkStore.class);
    private static final String BOOKMARK_DIR = "bookmarks";

    @Autowired
    private AgentProperties properties;

    /**
     * 保存模板快照并返回存储文件名。
     */
    public String saveTemplate(String templateName, byte[] content) {
        Path root = bookmarkRoot();
        String extension = extension(templateName);
        String storedName = UUID.randomUUID().toString().replace("-", "") + extension;
        Path target = root.resolve(storedName).normalize();
        if (!target.startsWith(root)) {
            throw new BadRequestException("非法的收藏模板存储路径");
        }
        try {
            Files.write(target, content, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (IOException e) {
            log.error("写入收藏模板快照失败: path={}", target, e);
            throw new BadRequestException("保存收藏模板失败：" + e.getMessage());
        }
        return storedName;
    }

    public byte[] read(ReportBookmarkEntity entity) {
        Path path = resolvePath(entity);
        try {
            return Files.readAllBytes(path);
        } catch (IOException e) {
            log.warn("读取收藏模板快照失败: bookmarkId={}, path={}", entity.getId(), path, e);
            throw new NotFoundException("收藏的模板文件不存在或已损坏");
        }
    }

    public Path resolvePath(ReportBookmarkEntity entity) {
        if (entity == null || !StringUtils.hasText(entity.getTemplateStoredName())) {
            throw new NotFoundException("收藏的模板文件不存在");
        }
        Path root = bookmarkRoot();
        Path path = root.resolve(entity.getTemplateStoredName()).normalize();
        if (!path.startsWith(root)) {
            throw new NotFoundException("收藏的模板文件不存在");
        }
        return path;
    }

    /**
     * 删除收藏模板快照；文件缺失时静默返回。
     */
    public void deleteTemplate(ReportBookmarkEntity entity) {
        if (entity == null) {
            return;
        }
        try {
            Files.deleteIfExists(resolvePath(entity));
        } catch (NotFoundException e) {
            log.debug("收藏模板快照已不存在，跳过清理: bookmarkId={}", entity.getId());
        } catch (IOException e) {
            log.warn("删除收藏模板快照失败: bookmarkId={}, error={}",
                    entity.getId(), e.getMessage());
        }
    }

    private Path bookmarkRoot() {
        String configured = properties.getReport().getStorageDir();
        Path root = Paths.get(StringUtils.hasText(configured) ? configured : "./data/reports")
                .toAbsolutePath().normalize()
                .resolve(BOOKMARK_DIR);
        try {
            Files.createDirectories(root);
        } catch (IOException e) {
            log.error("无法创建报表收藏存储目录: {}", root, e);
            throw new IllegalStateException("无法创建报表收藏存储目录: " + root, e);
        }
        return root;
    }

    private String extension(String fileName) {
        String lower = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        return lower.endsWith(".xls") ? ".xls" : ".xlsx";
    }
}
