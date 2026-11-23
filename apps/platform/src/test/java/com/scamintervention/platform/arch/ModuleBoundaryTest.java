package com.scamintervention.platform.arch;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** AC-8: the product code obeys every module boundary rule. */
@AnalyzeClasses(packages = "com.scamintervention.platform", importOptions = ImportOption.DoNotIncludeTests.class)
class ModuleBoundaryTest {

    @ArchTest
    static final ArchRule featureSchemaIsPrivate = ArchitectureRules.FEATURE_SCHEMA_IS_PRIVATE;

    @ArchTest
    static final ArchRule workerDoesNotUseControllers = ArchitectureRules.WORKER_DOES_NOT_USE_CONTROLLERS;

    @ArchTest
    static final ArchRule onlyTransferUsesTransferRepository = ArchitectureRules.ONLY_TRANSFER_USES_TRANSFER_REPOSITORY;

    @ArchTest
    static final ArchRule rpcTypesStayInAi = ArchitectureRules.RPC_TYPES_STAY_IN_AI;

    @ArchTest
    static final ArchRule controllersAreApiOnly = ArchitectureRules.CONTROLLERS_ARE_API_ONLY;
}
