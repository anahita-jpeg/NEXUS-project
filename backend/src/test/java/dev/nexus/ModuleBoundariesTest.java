/*
 * Architecture test: the modular monolith's dependency rules (docs/ARCHITECTURE.md §2, ADR-0001) checked on the
 * compiled classes with ArchUnit, so a forbidden import fails the build instead of quietly eroding the design.
 *
 * Allowed direction (a module may use the ones to its right):
 *   conversation → knowledge → processing → document → project → workspace → identity → platform
 * Modules react to each other's deletions through events (e.g. WorkspaceDeletionRequested), which is how
 * "lower" modules stay unaware of the ones that build on them.
 */
package dev.nexus;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ModuleBoundariesTest {

    private static JavaClasses classes;

    @BeforeAll
    static void importClasses() {
        classes = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS).importPackages("dev.nexus");
    }

    private static void mustNotDependOn(String module, String... forbidden) {
        String[] packages = java.util.Arrays.stream(forbidden).map(m -> "dev.nexus." + m + "..").toArray(String[]::new);
        noClasses().that().resideInAPackage("dev.nexus." + module + "..")
                .should().dependOnClassesThat().resideInAnyPackage(packages)
                .because(module + " sits below " + String.join(", ", forbidden) + " in the module order")
                .check(classes);
    }

    @Test
    void platformDependsOnNoBusinessModule() {
        mustNotDependOn("platform", "identity", "workspace", "project", "document", "processing", "knowledge", "conversation");
    }

    @Test
    void identityKnowsNothingAboutWorkspacesOrContent() {
        mustNotDependOn("identity", "workspace", "project", "document", "processing", "knowledge", "conversation");
    }

    @Test
    void workspaceDoesNotKnowWhatIsInsideIt() {
        mustNotDependOn("workspace", "project", "document", "processing", "knowledge", "conversation");
    }

    @Test
    void projectDoesNotKnowDocumentsOrAi() {
        mustNotDependOn("project", "document", "processing", "knowledge", "conversation");
    }

    @Test
    void documentDoesNotKnowProcessingOrAi() {
        mustNotDependOn("document", "processing", "knowledge", "conversation");
    }

    @Test
    void processingEngineDoesNotKnowTheAiPipeline() {
        // The engine only knows its DocumentPipeline interface; the knowledge module implements it.
        mustNotDependOn("processing", "knowledge", "conversation");
    }

    @Test
    void knowledgeDoesNotKnowConversations() {
        mustNotDependOn("knowledge", "conversation");
    }

    @Test
    void servicesAndRepositoriesNeverDependOnTheWebLayer() {
        noClasses().that().resideInAnyPackage("..application..", "..domain..", "..persistence..")
                .should().dependOnClassesThat().resideInAPackage("..api..")
                .because("HTTP concerns stay in controllers; services must be usable without the web layer")
                .check(classes);
    }
}
