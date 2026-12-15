
package com.upgradeguard.dependency.gradle;

import com.upgradeguard.dependency.discovery.BuildFileContent;
import com.upgradeguard.dependency.discovery.BuildTool;
import com.upgradeguard.dependency.discovery.DependencyDeclaration;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class GradleDependencyParser {


    private static final Pattern GROOVY_PATTERN = Pattern.compile(
            "(implementation|api|compileOnly|runtimeOnly|testImplementation|testRuntimeOnly|testCompileOnly)\\s+['\"]([^:'\"]+):([^:'\"]+)(?::([^'\"]+))?['\"]"
    );

    private static final Pattern KOTLIN_PATTERN = Pattern.compile(
            "(implementation|api|compileOnly|runtimeOnly|testImplementation|testRuntimeOnly|testCompileOnly)\\s*\\(\\s*['\"]([^:'\"]+):([^:'\"]+)(?::([^'\"]+))?['\"]\\s*\\)"
    );
    private static final Pattern VERSION_VARIABLE_PATTERN = Pattern.compile(
            "(?m)^\\s*(?:val\\s+)?([A-Za-z][A-Za-z0-9_]*)\\s*=\\s*['\"]([^'\"]+)['\"]\\s*$"
    );

    public List<DependencyDeclaration> parse(BuildFileContent buildFile) {

        List<DependencyDeclaration> dependencies = new ArrayList<>();

        Pattern pattern;

        if (buildFile.buildTool() == BuildTool.GRADLE) {
            pattern = GROOVY_PATTERN;
        } else if (buildFile.buildTool() == BuildTool.GRADLE_KOTLIN) {
            pattern = KOTLIN_PATTERN;
        } else {
            return dependencies;
        }

        Map<String, String> variables =
                extractVersionVariables(buildFile.content());

        Matcher matcher = pattern.matcher(buildFile.content());

        while (matcher.find()) {

            String configuration = matcher.group(1);
            String groupId = matcher.group(2);
            String artifactId = matcher.group(3);

            String version = resolveVersion(
                    matcher.group(4),
                    variables
            );

            dependencies.add(
                    new DependencyDeclaration(
                            groupId,
                            artifactId,
                            version,
                            configuration,
                            false,
                            buildFile.filePath(),
                            "DIRECT"
                    )
            );
        }

        return dependencies;
    }


    private Map<String, String> extractVersionVariables(String content) {

        Map<String, String> variables = new HashMap<>();

        Matcher matcher = VERSION_VARIABLE_PATTERN.matcher(content);

        while (matcher.find()) {
            variables.put(matcher.group(1), matcher.group(2));
        }

        return variables;
    }
    private String resolveVersion(
            String version,
            Map<String, String> variables
    ) {

        if (version == null) {
            return null;
        }

        String variableName = version;

        if (version.startsWith("${") && version.endsWith("}")) {
            variableName = version.substring(2, version.length() - 1);
        } else if (version.startsWith("$")) {
            variableName = version.substring(1);
        } else {
            return version;
        }

        return variables.getOrDefault(variableName, version);
    }
}
