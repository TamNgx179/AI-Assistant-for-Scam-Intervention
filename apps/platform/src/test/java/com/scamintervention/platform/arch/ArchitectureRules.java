package com.scamintervention.platform.arch;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.simpleNameEndingWith;
import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.annotatedWith;
import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.metaAnnotatedWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Controller;

/**
 * Module boundary rules from docs/architecture.md ("Test ArchUnit ModuleBoundaryTest"),
 * plus "controllers are api-only". Package patterns are relative ({@code ..features..}),
 * so the same rules run against the product and against the violation fixtures.
 *
 * <p>Several target packages are still empty; {@code allowEmptyShould(true)} keeps those
 * rules armed, and ModuleBoundaryViolationTest proves each one fails on a real violation.
 */
final class ArchitectureRules {

    /**
     * gRPC, protobuf and the code generated from proto/ai/v1 (java_package features.ai.grpc.v1):
     * only the ai feature may touch them.
     */
    static final String[] RPC_PACKAGES = {"io.grpc..", "com.google.protobuf..", "..features.ai.grpc.."};

    private static final Pattern FEATURE = Pattern.compile("(?:^|\\.)features\\.([^.]+)");

    private ArchitectureRules() {
    }

    /** 9a: features.Y.schema (entities, repositories) is reachable only from features.Y. */
    static final ArchRule FEATURE_SCHEMA_IS_PRIVATE = classes()
            .should(new ArchCondition<JavaClass>("only depend on the schema package of their own feature") {
                @Override
                public void check(JavaClass origin, ConditionEvents events) {
                    String ownFeature = featureOf(origin.getPackageName());
                    for (Dependency dependency : origin.getDirectDependenciesFromSelf()) {
                        String targetPackage = dependency.getTargetClass().getBaseComponentType().getPackageName();
                        String targetFeature = featureOf(targetPackage);
                        boolean intoSchema = targetFeature != null
                                && (targetPackage.endsWith("features." + targetFeature + ".schema")
                                        || targetPackage.contains("features." + targetFeature + ".schema."));
                        if (intoSchema && !targetFeature.equals(ownFeature)) {
                            events.add(SimpleConditionEvent.violated(dependency, dependency.getDescription()));
                        }
                    }
                }
            })
            .allowEmptyShould(true);

    /** 9b: the worker never reaches into web controllers. */
    static final ArchRule WORKER_DOES_NOT_USE_CONTROLLERS = noClasses()
            .that().resideInAPackage("..worker..")
            .should().dependOnClassesThat(controllers())
            .allowEmptyShould(true);

    /** 9c: only the transfer feature may use TransferRepository. */
    static final ArchRule ONLY_TRANSFER_USES_TRANSFER_REPOSITORY = noClasses()
            .that().resideOutsideOfPackage("..features.transfer..")
            .should().dependOnClassesThat().haveSimpleName("TransferRepository")
            .allowEmptyShould(true);

    /** 9d: generated gRPC/protobuf types stay inside features.ai. */
    static final ArchRule RPC_TYPES_STAY_IN_AI = rpcTypesStayInAi(RPC_PACKAGES);

    static ArchRule rpcTypesStayInAi(String... rpcPackages) {
        return noClasses()
                .that().resideOutsideOfPackage("..features.ai..")
                .should().dependOnClassesThat().resideInAnyPackage(rpcPackages)
                .allowEmptyShould(true);
    }

    /** 9e: controllers exist only in the api process role. */
    static final ArchRule CONTROLLERS_ARE_API_ONLY = classes()
            .that(controllers())
            .should(new ArchCondition<JavaClass>("be annotated with @Profile(\"api\")") {
                @Override
                public void check(JavaClass controller, ConditionEvents events) {
                    List<String> profiles = controller.isAnnotatedWith(Profile.class)
                            ? Arrays.asList(controller.getAnnotationOfType(Profile.class).value())
                            : List.of();
                    if (!profiles.equals(List.of("api"))) {
                        events.add(SimpleConditionEvent.violated(controller,
                                controller.getName() + " has profiles " + profiles + " instead of [api]"));
                    }
                }
            })
            .allowEmptyShould(true);

    static final List<ArchRule> ALL = List.of(
            FEATURE_SCHEMA_IS_PRIVATE,
            WORKER_DOES_NOT_USE_CONTROLLERS,
            ONLY_TRANSFER_USES_TRANSFER_REPOSITORY,
            RPC_TYPES_STAY_IN_AI,
            CONTROLLERS_ARE_API_ONLY);

    private static DescribedPredicate<JavaClass> controllers() {
        return simpleNameEndingWith("Controller")
                .or(annotatedWith(Controller.class))
                .or(metaAnnotatedWith(Controller.class))
                .as("controllers");
    }

    static String featureOf(String packageName) {
        Matcher matcher = FEATURE.matcher(packageName);
        return matcher.find() ? matcher.group(1) : null;
    }
}
