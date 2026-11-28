package com.scamintervention.platform.arch;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

/**
 * EC-6: each boundary rule must fail on a fixture that breaks it. Without this, a rule that
 * matches nothing (most target packages are still empty) would pass forever. Fixtures live in
 * com.scamintervention.archfixture, outside the product package and its component scan.
 */
class ModuleBoundaryViolationTest {

    private static final String FIXTURES = "com.scamintervention.archfixture.";
    private static final String FAKE_RPC = "..archfixture.d.fakegrpc..";

    @Test
    void rule9aFailsWhenAFeatureUsesAnotherFeaturesSchema() {
        assertViolation(ArchitectureRules.FEATURE_SCHEMA_IS_PRIVATE, "a", "AlphaService", "BetaService");
    }

    @Test
    void rule9bFailsWhenTheWorkerUsesAController() {
        assertViolation(ArchitectureRules.WORKER_DOES_NOT_USE_CONTROLLERS, "b", "SomeJob", null);
    }

    @Test
    void rule9cFailsWhenAnotherFeatureUsesTransferRepository() {
        assertViolation(ArchitectureRules.ONLY_TRANSFER_USES_TRANSFER_REPOSITORY, "c", "ReviewQuery", "TransferService");
    }

    @Test
    void rule9dFailsWhenRpcTypesLeakOutOfAi() {
        assertViolation(ArchitectureRules.rpcTypesStayInAi(FAKE_RPC), "d", "Leaky", "Adapter");
    }

    @Test
    void rule9dFailsWhenGeneratedAiTypesAreUsedOutsideAi() {
        assertViolation(ArchitectureRules.RPC_TYPES_STAY_IN_AI, "f", "UsesGeneratedProto", null);
    }

    @Test
    void rule9eFailsForControllersWithoutTheApiProfile() {
        ArchRule rule = ArchitectureRules.CONTROLLERS_ARE_API_ONLY;
        assertThatThrownBy(() -> rule.check(fixture("e")))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("NoProfileController")
                .hasMessageContaining("WorkerProfileController")
                .message().doesNotContain("e.features.z.ApiController");
    }

    @Test
    void compliantFixturePassesEveryRule() {
        JavaClasses ok = fixture("ok");
        for (ArchRule rule : ArchitectureRules.ALL) {
            assertThatCode(() -> rule.check(ok)).as(rule.getDescription()).doesNotThrowAnyException();
        }
        assertThatCode(() -> ArchitectureRules.rpcTypesStayInAi(FAKE_RPC).check(ok)).doesNotThrowAnyException();
    }

    private static void assertViolation(ArchRule rule, String fixture, String violator, String allowed) {
        var thrown = assertThatThrownBy(() -> rule.check(fixture(fixture)))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(violator);
        if (allowed != null) {
            // the compliant neighbour in the same fixture must not be reported
            thrown.message().doesNotContain("." + allowed + ".");
        }
    }

    private static JavaClasses fixture(String name) {
        return new ClassFileImporter().importPackages(FIXTURES + name);
    }
}
