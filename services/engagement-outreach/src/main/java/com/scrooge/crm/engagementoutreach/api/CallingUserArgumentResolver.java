package com.scrooge.crm.engagementoutreach.api;

import com.scrooge.crm.engagementoutreach.domain.access.CallerIdentity;
import org.springframework.core.MethodParameter;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/** Supplies {@link CallingUser} parameters from the principal the security filters set. */
final class CallingUserArgumentResolver implements HandlerMethodArgumentResolver {

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.getParameterType() == CallingUser.class;
    }

    @Override
    public CallingUser resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
            NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof CallerIdentity caller)) {
            // The filter chain guarantees a CallerIdentity on /api/**; reaching here is a wiring bug.
            throw new IllegalStateException("No authorized caller on an API request");
        }
        return new CallingUser(caller.userId(), caller.role());
    }
}
