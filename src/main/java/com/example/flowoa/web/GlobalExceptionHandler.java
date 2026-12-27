package com.example.flowoa.web;

import java.net.URI;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.ui.Model;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;
import org.springframework.web.util.DisconnectedClientHelper;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import com.example.flowoa.exception.BusinessException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@ControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final DisconnectedClientHelper disconnected = new DisconnectedClientHelper(
            GlobalExceptionHandler.class.getName());

    /**
     * 业务异常统一以站内提示返回：POST 失败回到来源页，GET 失败回到来源页或工作台。
     */
    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public String tooLarge(HttpServletResponse response, Model model) {
        response.setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
        model.addAttribute("errorCode", response.getStatus());
        model.addAttribute("errorTitle", "附件超过大小限制");
        model.addAttribute("errorMessage", "请重新选择附件，每份申请最多 5 个文件，单个不超过 5 MB。");
        return "error/error";
    }

    @ExceptionHandler(BusinessException.class)
    public String handleBusinessException(BusinessException exception, HttpServletRequest request,
                                          RedirectAttributes redirectAttributes) {
        redirectAttributes.addFlashAttribute("error", exception.getMessage());
        String target = safeReferer(request);
        return "redirect:" + (target == null ? "/dashboard" : target);
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public String handleOptimisticLock(OptimisticLockingFailureException exception, HttpServletRequest request,
                                       RedirectAttributes redirectAttributes) {
        log.warn("并发更新冲突：{}", exception.getMessage());
        redirectAttributes.addFlashAttribute("error", "内容已更新，请核对后重试");
        String target = safeReferer(request);
        return "redirect:" + (target == null ? "/dashboard" : target);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public String handleDataIntegrity(DataIntegrityViolationException exception, HttpServletRequest request,
                                      RedirectAttributes redirectAttributes) {
        log.warn("数据约束冲突：{}", exception.getMostSpecificCause().getMessage());
        redirectAttributes.addFlashAttribute("error", "操作未完成，请检查是否有重复或关联的记录");
        String target = safeReferer(request);
        return "redirect:" + (target == null ? "/dashboard" : target);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public String handleAccessDenied(HttpServletResponse response) {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        return "error/403";
    }

    @ExceptionHandler({ MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class,
            org.springframework.beans.InvalidPropertyException.class })
    public String handleBadRequest(Exception exception, HttpServletResponse response, Model model) {
        response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
        model.addAttribute("errorTitle", "信息有误或不完整");
        model.addAttribute("errorMessage", "请检查链接或填写的内容后重试。");
        return "error/error";
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public String handleNotFound(HttpServletResponse response) {
        response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        return "error/404";
    }

    @ExceptionHandler(Exception.class)
    public String handleUnexpected(Exception exception, HttpServletRequest request, HttpServletResponse response) {
        // 静态文件传输中切换页面，浏览器可能主动断开。仅在响应传输阶段识别断开，
        // 避免将数据库、邮件等上游连接故障误判为用户取消。
        if ((response.isCommitted() || request.getAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE)
                instanceof ResourceHttpRequestHandler) && disconnected.checkAndLogClientDisconnectedException(exception)) {
            return null;
        }
        log.error("未处理的服务端异常", exception);
        if (response.isCommitted()) return null;
        response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        return "error/500";
    }

    /**
     * 只允许跳回当前站点的地址，避免开放重定向。
     */
    private String safeReferer(HttpServletRequest request) {
        String referer = request.getHeader("Referer");
        if (referer == null || referer.isBlank() || referer.startsWith("//")) {
            return null;
        }
        try {
            URI uri = URI.create(referer);
            // fetch 跟随重定向时保留来源页。若该详情已不可见，不能再把 GET 重定向回自身。
            if ("GET".equals(request.getMethod()) && request.getRequestURI().equals(uri.getRawPath())) {
                return null;
            }
            if (!referer.startsWith("/") && (!uri.isAbsolute()
                    || !Objects.equals(uri.getHost(), request.getServerName())
                    || uri.getPort() != request.getServerPort())) {
                return null;
            }
            String path = uri.getRawPath();
            if (path == null || !path.startsWith("/") || path.startsWith("//")) {
                return null;
            }
            return uri.getRawQuery() == null ? path : path + "?" + uri.getRawQuery();
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}
