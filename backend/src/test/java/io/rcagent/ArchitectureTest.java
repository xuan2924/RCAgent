package io.rcagent;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaParameter;
import com.tngtech.archunit.core.domain.JavaType;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.library.freeze.FreezingArchRule;

import org.apache.ibatis.annotations.Mapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executors;

/**
 * Enforces the module-boundary rules of backend/AGENTS.md. Layering and row exposure are frozen
 * against the committed store under src/test/resources/archunit_store: existing violations are
 * tolerated until fixed, any new one fails the build.
 */
@AnalyzeClasses(packages = "io.rcagent", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {
    private static final String ROOT = "io.rcagent";

    // Adapters are recognised by framework package or by the repository's adapter naming, since
    // infrastructure classes share feature packages with services instead of living in their own.
    private static final List<String> INFRASTRUCTURE_PACKAGES =
            List.of(
                    "org.apache.ibatis",
                    "org.springframework.jdbc",
                    "org.springframework.kafka",
                    "org.springframework.data.redis",
                    "com.clickhouse",
                    "dev.langchain4j");
    private static final List<String> ADAPTER_PREFIXES =
            List.of("MyBatis", "ClickHouse", "DeepSeek", "OpenAi", "HttpMock");

    private static boolean isMapper(JavaClass type) {
        return type.isAnnotatedWith(Mapper.class);
    }

    /** Persistence rows are the record types MyBatis maps, declared inside {@code @Mapper} interfaces. */
    private static boolean isPersistenceRow(JavaClass type) {
        return type.getEnclosingClass().map(ArchitectureTest::isMapper).orElse(false);
    }

    private static final DescribedPredicate<JavaClass> INFRASTRUCTURE =
            DescribedPredicate.describe(
                    "infrastructure adapters (MyBatis mappers and rows, MyBatis/ClickHouse stores,"
                            + " Kafka, Redis, JDBC, model and mock-control clients)",
                    type ->
                            isMapper(type)
                                    || isPersistenceRow(type)
                                    || INFRASTRUCTURE_PACKAGES.stream()
                                            .anyMatch(p -> type.getPackageName().startsWith(p))
                                    || (type.getPackageName().startsWith(ROOT)
                                            && (ADAPTER_PREFIXES.stream()
                                                            .anyMatch(type.getSimpleName()::startsWith)
                                                    || type.getSimpleName().endsWith("Http"))));

    @ArchTest
    static final ArchRule controllers_do_not_depend_on_infrastructure_adapters =
            FreezingArchRule.freeze(
                    noClasses()
                            .that()
                            .areAnnotatedWith(RestController.class)
                            .should()
                            .dependOnClassesThat(INFRASTRUCTURE));

    @ArchTest
    static final ArchRule controllers_do_not_expose_persistence_rows =
            FreezingArchRule.freeze(
                    methods()
                            .that()
                            .arePublic()
                            .and()
                            .areDeclaredInClassesThat()
                            .areAnnotatedWith(RestController.class)
                            .should(notExposePersistenceRows()));

    @ArchTest
    static final ArchRule no_executors_thread_pool_factories =
            noClasses()
                    .should()
                    .callMethodWhere(
                            DescribedPredicate.describe(
                                    "Executors.new*ThreadPool (use an explicit ThreadPoolExecutor with a bounded queue)",
                                    (JavaMethodCall call) ->
                                            call.getTargetOwner().isEquivalentTo(Executors.class)
                                                    && call.getName().matches("new\\w*ThreadPool")));

    @ArchTest
    static final ArchRule services_do_not_use_value_injection =
            classes()
                    .that()
                    .areAnnotatedWith(Service.class)
                    .or()
                    .haveSimpleNameEndingWith("Service")
                    .should(notUseValueAnnotation());

    @ArchTest
    static final ArchRule transactional_methods_are_not_self_invoked =
            classes().should(notSelfInvokeTransactionalMethods());

    private static ArchCondition<JavaMethod> notExposePersistenceRows() {
        return new ArchCondition<>(
                "not return or take as @RequestBody a @Mapper row type, including through record fields") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                for (JavaClass row : rowsIn(method.getReturnType())) {
                    events.add(
                            SimpleConditionEvent.violated(
                                    method,
                                    method.getFullName() + " returns persistence row " + row.getName()));
                }
                for (JavaParameter parameter : method.getParameters()) {
                    if (!parameter.isAnnotatedWith(RequestBody.class)) continue;
                    for (JavaClass row : rowsIn(parameter.getType())) {
                        events.add(
                                SimpleConditionEvent.violated(
                                        method,
                                        method.getFullName()
                                                + " takes persistence row "
                                                + row.getName()
                                                + " as request body"));
                    }
                }
            }
        };
    }

    private static Set<JavaClass> rowsIn(JavaType type) {
        Set<JavaClass> found = new TreeSet<>(Comparator.comparing(JavaClass::getName));
        Set<JavaClass> seen = new HashSet<>();
        for (JavaClass raw : type.getAllInvolvedRawTypes()) collectRows(raw, seen, found);
        return found;
    }

    private static void collectRows(JavaClass type, Set<JavaClass> seen, Set<JavaClass> found) {
        if (!type.getPackageName().startsWith(ROOT) || !seen.add(type)) return;
        if (isPersistenceRow(type)) {
            found.add(type);
            return;
        }
        for (JavaField field : type.getFields()) {
            if (field.getModifiers().contains(JavaModifier.STATIC)) continue;
            for (JavaClass raw : field.getType().getAllInvolvedRawTypes()) collectRows(raw, seen, found);
        }
    }

    private static ArchCondition<JavaClass> notUseValueAnnotation() {
        return new ArchCondition<>("not use @Value (bind configuration properties and inject them)") {
            @Override
            public void check(JavaClass type, ConditionEvents events) {
                for (JavaField field : type.getFields()) {
                    if (field.isAnnotatedWith(Value.class)) {
                        events.add(SimpleConditionEvent.violated(field, field.getFullName() + " is annotated with @Value"));
                    }
                }
                for (JavaCodeUnit unit : type.getCodeUnits()) {
                    if (unit.isAnnotatedWith(Value.class)) {
                        events.add(SimpleConditionEvent.violated(unit, unit.getFullName() + " is annotated with @Value"));
                    }
                    for (JavaParameter parameter : unit.getParameters()) {
                        if (parameter.isAnnotatedWith(Value.class)) {
                            events.add(
                                    SimpleConditionEvent.violated(
                                            unit, unit.getFullName() + " has a @Value parameter"));
                        }
                    }
                }
            }
        };
    }

    // Self-invocation bypasses the Spring proxy, so the callee's propagation and rollback rules are
    // silently ignored. Calls from lambdas and inner classes reach the outer instance the same way.
    // Caught: direct calls within the same class (including its lambdas and inner classes) to a
    // method annotated @Transactional, or to a public method of a class annotated @Transactional.
    // Not caught: calling back into itself through an interface or superclass reference,
    // reflective calls, and runtime paths such as AopContext.currentProxy().
    private static ArchCondition<JavaClass> notSelfInvokeTransactionalMethods() {
        return new ArchCondition<>("not call its own @Transactional methods directly") {
            @Override
            public void check(JavaClass type, ConditionEvents events) {
                for (JavaMethodCall call : type.getMethodCallsFromSelf()) {
                    if (!isSameInstanceChain(type, call.getTargetOwner())) continue;
                    Optional<JavaMethod> target = call.getTarget().resolveMember();
                    if (target.isPresent() && isTransactional(target.get())) {
                        events.add(SimpleConditionEvent.violated(call, call.getDescription()));
                    }
                }
            }
        };
    }

    private static boolean isSameInstanceChain(JavaClass caller, JavaClass owner) {
        for (Optional<JavaClass> current = Optional.of(caller);
                current.isPresent();
                current = current.get().getEnclosingClass()) {
            if (current.get().equals(owner)) return true;
        }
        return false;
    }

    private static boolean isTransactional(JavaMethod method) {
        return method.isAnnotatedWith(Transactional.class)
                || (method.getOwner().isAnnotatedWith(Transactional.class)
                        && method.getModifiers().contains(JavaModifier.PUBLIC));
    }
}
