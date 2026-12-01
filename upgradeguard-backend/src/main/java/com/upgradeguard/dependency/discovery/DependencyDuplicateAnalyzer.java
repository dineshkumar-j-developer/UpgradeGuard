
package com.upgradeguard.dependency.discovery;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class DependencyDuplicateAnalyzer {

    public List<DependencyDeclaration> findDuplicates(
            List<DependencyDeclaration> dependencies
    ) {

        Map<String, List<DependencyDeclaration>> grouped =
                new HashMap<>();

        for (DependencyDeclaration dependency : dependencies) {

            String key = dependency.sourceFile()
                    + "|"
                    + dependency.groupId()
                    + ":"
                    + dependency.artifactId();

            grouped.computeIfAbsent(
                    key,
                    ignored -> new ArrayList<>()
            ).add(dependency);
        }

        List<DependencyDeclaration> duplicates =
                new ArrayList<>();

        for (List<DependencyDeclaration> group : grouped.values()) {

            if (group.size() > 1) {
                duplicates.addAll(group);
            }
        }

        return duplicates;
    }
}
