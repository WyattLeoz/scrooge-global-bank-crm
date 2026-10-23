package com.scrooge.crm.engagementoutreach.infrastructure.scope;

import com.scrooge.crm.engagementoutreach.domain.scope.PublishedOperation;
import java.lang.reflect.*;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.support.StaticMethodMatcherPointcutAdvisor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;

/** Lazy advice avoids initializing persistence/configuration while Spring is discovering advisors. */
@Component
public class PublishedOperationAdvisor extends StaticMethodMatcherPointcutAdvisor {
    public PublishedOperationAdvisor(ObjectProvider<PublishedOperationBoundary> boundary) {
        setOrder(Ordered.HIGHEST_PRECEDENCE + 50);
        setAdvice((MethodInterceptor) invocation -> boundary.getObject().invoke(invocation));
    }
    @Override public boolean matches(Method method, Class<?> targetClass) {
        return Modifier.isPublic(method.getModifiers()) && targetClass.isAnnotationPresent(PublishedOperation.class)
                && method.getDeclaringClass() != Object.class;
    }
}
