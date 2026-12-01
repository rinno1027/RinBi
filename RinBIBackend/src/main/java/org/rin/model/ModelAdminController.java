package org.rin.model;

import org.rin.auth.AuthService;
import org.rin.auth.AuthUser;
import org.rin.model.dto.AdminModelView;
import org.rin.model.dto.ModelConfigRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理员模型配置接口：/api/admin/models。
 *
 * <p>由登录拦截器保护，并在 {@link ModelConfigService} 中再次校验 ADMIN 角色。</p>
 */
@RestController
@RequestMapping("/api/admin/models")
public class ModelAdminController {

    @Autowired
    private ModelConfigService modelConfigService;

    @GetMapping
    public List<AdminModelView> models(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser actor) {
        return modelConfigService.listModels(actor);
    }

    @PostMapping
    public AdminModelView create(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser actor,
            @RequestBody(required = false) ModelConfigRequest request) {
        return modelConfigService.createModel(actor, request);
    }

    @PutMapping("/{modelId}")
    public AdminModelView update(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser actor,
            @PathVariable Long modelId,
            @RequestBody(required = false) ModelConfigRequest request) {
        return modelConfigService.updateModel(actor, modelId, request);
    }

    @DeleteMapping("/{modelId}")
    public ResponseEntity<Void> delete(
            @RequestAttribute(AuthService.AUTH_USER_ATTRIBUTE) AuthUser actor,
            @PathVariable Long modelId) {
        modelConfigService.deleteModel(actor, modelId);
        return ResponseEntity.noContent().build();
    }
}
