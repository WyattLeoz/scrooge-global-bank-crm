package com.scrooge.crm.clientrequest.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchRule;
import java.util.Set;

/**
 * Client Memory is its own bounded context inside the case service's one deployable: {@code domain.memory} and
 * {@code domain.notetaker}. It reaches the rest of the service's domain only through a port (an interface named
 * {@code ...Port}, or a type declared in one), the exceptions those ports throw, and a small shared kernel. Case Desk code
 * may use Client Memory, as meeting notes take in a notetaker transcript, but not the other way round.
 */
final class ClientMemoryModuleRule {

    static final String ROOT = "com.scrooge.crm.clientrequest.";
    static final String[] MODULE = {ROOT + "domain.memory..", ROOT + "domain.notetaker.."};

    /**
     * Types both sides share: audit records, the client as Client Management describes them, transcript lines, and the
     * feature name the language-model port takes.
     */
    static final Set<String> SHARED_KERNEL = Set.of(
        ROOT + "domain.AuditOutbox",
        ROOT + "domain.AuditOutboxRepository",
        ROOT + "domain.ClientContact",
        ROOT + "domain.RequestCategory",
        ROOT + "domain.meetings.Sentence",
        ROOT + "domain.meetings.MeetingFactChecks",
        ROOT + "domain.classification.KeywordClassifier",
        ROOT + "domain.classification.AiFeature");

    static final ArchRule RULE = classes()
        .that().resideInAnyPackage(MODULE)
        .should().onlyDependOnClassesThat(allowed())
        .as("Client Memory reaches case code only through a port")
        .because("Client Memory is its own bounded context; see docs/architecture/overview.md");

    private ClientMemoryModuleRule() {
    }

    private static DescribedPredicate<JavaClass> allowed() {
        return DescribedPredicate.describe("outside the service, in Client Memory, a port, a port's exception or the shared kernel",
            ClientMemoryModuleRule::allowed);
    }

    private static boolean allowed(JavaClass target) {
        JavaClass type = target.isArray() ? target.getBaseComponentType() : target;
        if (!type.getPackageName().startsWith(ROOT.substring(0, ROOT.length() - 1))) {
            return true;
        }
        String name = type.getName();
        if (name.startsWith(ROOT + "domain.memory.") || name.startsWith(ROOT + "domain.notetaker.")) {
            return true;
        }
        return isPort(type) || type.isAssignableTo(RuntimeException.class) || SHARED_KERNEL.contains(name);
    }

    private static boolean isPort(JavaClass type) {
        for (JavaClass current = type; current != null; current = current.getEnclosingClass().orElse(null)) {
            if (current.isInterface() && current.getSimpleName().endsWith("Port")) {
                return true;
            }
        }
        return false;
    }
}
