package dev.alertops;

import org.junit.jupiter.api.Test;

import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.docs.Documenter;

/**
 * Verifies the application module structure (no cycles, no access to internals) and
 * writes the module diagrams to {@code docs/architecture}.
 */
class ModularityTests {

	static final ApplicationModules modules = ApplicationModules.of(AlertOpsApplication.class);

	@Test
	void verifiesModularStructure() {
		modules.verify();
	}

	@Test
	void writeDocumentation() {
		new Documenter(modules, Documenter.Options.defaults().withOutputFolder("docs/architecture"))
			.writeModulesAsPlantUml()
			.writeIndividualModulesAsPlantUml()
			.writeModuleCanvases()
			// Last: it links the files written above (and earlier writes clear the folder).
			.writeAggregatingDocument();
	}

}
