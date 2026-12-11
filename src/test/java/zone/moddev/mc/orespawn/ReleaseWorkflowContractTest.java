package zone.moddev.mc.orespawn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Properties;

import org.junit.jupiter.api.Test;

class ReleaseWorkflowContractTest {
	@Test
	void legacyCompilerLibrariesAreChecksumBoundToTheOfficialSource() throws Exception {
		assertTrue(readFile("build.gradle").contains("apply from: 'gradle/legacy-libraries.gradle'"));
		String bootstrap = readFile("gradle/legacy-libraries.gradle");
		assertTrue(bootstrap.contains("https://libraries.minecraft.net/${path}"));
		assertTrue(bootstrap.contains("09ADF7955BAA6BDDF57A4BDBF9A91CF690261314969B59A18085ECE1E05ECCF9"));
		assertTrue(bootstrap.contains("0C3085CB93C3EF95D731C274B6F2DD195AA0405FE9328D69CAB7F5E899D5E124"));
		assertTrue(bootstrap.contains("if (sha256(bytes) != expected)"));
		assertTrue(bootstrap.contains("if (gradle.startParameter.offline)"));
	}

	@Test
	void heavyServerQualificationIsExplicitAndHostedArtifactsUseCurrentVersion() throws Exception {
		String integration = readFile("gradle/verification/legacy-and-migration.gradle");
		assertTrue(integration.contains("tasks.register('localQualificationTest')"));
		for (String task : new String[] {
				"surfaceIntegrationTest", "legacyMineralogyMigrationTest", "legacyAbiIntegrationTest" }) {
			assertFalse(integration.contains("check.dependsOn " + task));
			assertTrue(integration.contains("tasks.named('" + task + "')"));
		}
		Properties properties = new Properties();
		try (InputStream input = Files.newInputStream(Paths.get("gradle.properties"))) {
			properties.load(input);
		}
		String ci = readWorkflow("ci.yml");
		String prefix = "build/libs/OreSpawn-" + properties.getProperty("mod_version");
		assertTrue(ci.contains(prefix + ".jar"));
		assertTrue(ci.contains(prefix + "-sources.jar"));
		assertTrue(ci.contains(prefix + "-javadoc.jar"));
		assertFalse(ci.contains("./gradlew localQualificationTest"));
	}

	@Test
	void releaseAndHostedWorkflowContractsRemainTargetNative() throws Exception {
		Properties properties = new Properties();
		try (InputStream input = Files.newInputStream(Paths.get("gradle.properties"))) {
			properties.load(input);
		}
		assertEquals("zone.moddev.mc.orespawn", properties.getProperty("mod_group"));
		assertEquals("OreSpawn", properties.getProperty("mod_artifact"));
		assertEquals("Minecraft Mod Development", properties.getProperty("mod_vendor"));

		String build = readFile("build.gradle");
		String publishing = readFile("gradle/release/publishing.gradle");
		String artifacts = readFile("gradle/release/artifacts.gradle");
		assertTrue(build.contains("apply from: 'gradle/release/publishing.gradle'"));
		assertTrue(build.contains("apply from: 'gradle/verification/legacy-and-migration.gradle'"));
		assertTrue(publishing.contains("tasks.register('verifyMavenCoordinates')"));
		assertTrue(publishing.contains("generatePomFileForMavenJavaPublication"));
		assertTrue(publishing.contains("dependsOn tasks.named('verifyMavenCoordinates')"));
		assertTrue(build.contains("'Implementation-Vendor'     : project.mod_vendor"));
		assertTrue(artifacts.contains("manifest.getValue('Implementation-Vendor') != project.mod_vendor"));
		assertTrue(build.contains("expectedMavenCoordinate"));
		assertFalse(build.contains("Mavenizer compatibility"));
		assertTrue(build.contains("args 'nogui'"));
		assertFalse(build.contains("args '--nogui'"));

		String ci = readWorkflow("ci.yml");
		String codeql = readWorkflow("codeql-analysis.yml");
		for (String workflow : new String[] { ci, codeql }) {
			assertFalse(workflow.contains("distribution: microsoft"));
			assertTrue(workflow.contains("java-version: '25.0.3+9.0.LTS'"));
			assertTrue(workflow.contains("java-version: '8.0.502+7'"));
			assertTrue(workflow.contains("java-version: '17.0.1+12'"));
			assertTrue(workflow.contains("-Dorg.gradle.java.installations.auto-detect=false"));
			assertTrue(workflow.contains("-Dorg.gradle.java.installations.auto-download=false"));
		}
		assertPinnedToolchains(ci, 2, 3);
		assertPinnedToolchains(codeql, 1, 1);
		assertTrue(ci.contains("name: Cold Forge bootstrap"));
		assertTrue(ci.contains("GRADLE_USER_HOME: ${{ runner.temp }}/orespawn-cold-gradle"));
		assertTrue(ci.contains("test ! -e .gradle"));
		assertTrue(ci.contains("test ! -e \"$GRADLE_USER_HOME\""));
		assertTrue(ci.contains("classes verifyLegacyFixtures"));
		assertTrue(ci.contains("--rerun-tasks --offline --no-daemon --no-build-cache"));
	}

	private static String readWorkflow(String name) throws Exception {
		return readFile(".github/workflows/" + name);
	}

	private static String readFile(String path) throws Exception {
		return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
	}

	private static void assertPinnedToolchains(String workflow, int expectedJobs, int expectedPathUses) {
		String java25 = "java-version: '25.0.3+9.0.LTS'";
		String java8 = "java-version: '8.0.502+7'";
		String java17 = "java-version: '17.0.1+12'";
		String paths = "$JAVA_HOME,$JAVA_HOME_8_X64,$JAVA_HOME_25_X64";
		assertEquals(expectedJobs, occurrences(workflow, java25));
		assertEquals(expectedJobs, occurrences(workflow, java8));
		assertEquals(expectedJobs, occurrences(workflow, java17));
		assertEquals(expectedPathUses, occurrences(workflow, paths));
		int cursor = 0;
		for (int job = 0; job < expectedJobs; job++) {
			int java25Index = workflow.indexOf(java25, cursor);
			int java8Index = workflow.indexOf(java8, java25Index + java25.length());
			int java17Index = workflow.indexOf(java17, java8Index + java8.length());
			assertTrue(java25Index >= cursor);
			assertTrue(java8Index > java25Index);
			assertTrue(java17Index > java8Index);
			cursor = java17Index + java17.length();
		}
	}

	private static int occurrences(String value, String needle) {
		int count = 0;
		int offset = 0;
		while ((offset = value.indexOf(needle, offset)) >= 0) {
			count++;
			offset += needle.length();
		}
		return count;
	}
}
