package com.upgradeguard.upgrade.service;

import com.upgradeguard.dependency.discovery.BuildFileContent;
import com.upgradeguard.dependency.discovery.BuildTool;
import com.upgradeguard.dependency.discovery.DependencyDiscoveryResult;
import com.upgradeguard.dependency.discovery.ManagedDependency;
import com.upgradeguard.dependency.discovery.MavenEffectiveModelBuilder;
import com.upgradeguard.upgrade.dto.AppliedUpgradeResponse;
import com.upgradeguard.upgrade.dto.DeclarationLocationResponse;
import com.upgradeguard.upgrade.dto.UpgradeApplicationStatus;
import com.upgradeguard.upgrade.dto.UpgradeProposalInput;
import com.upgradeguard.upgrade.dto.VersionControlSource;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Discovers where Maven dependency versions are controlled across a project snapshot
 * and safely applies unambiguous upgrades to an isolated working copy of the POMs.
 */
@Component
public class MavenPomVersionUpdater {

    private static final Pattern SINGLE_PROPERTY_PATTERN =
            Pattern.compile("^\\$\\{([^}]+)}$");

    private final MavenEffectiveModelBuilder effectiveModelBuilder;

    public MavenPomVersionUpdater() {
        this(new MavenEffectiveModelBuilder());
    }

    public MavenPomVersionUpdater(MavenEffectiveModelBuilder effectiveModelBuilder) {
        this.effectiveModelBuilder = effectiveModelBuilder;
    }

    public UpdateResult applyUpgrades(
            List<BuildFileContent> originalBuildFiles,
            List<UpgradeProposalInput> proposals,
            Path localRepositoryPath
    ) throws IOException {
        Map<String, String> workingXmlByPath = new LinkedHashMap<>();
        Map<String, BuildFileContent> templateByPath = new LinkedHashMap<>();
        for (BuildFileContent file : originalBuildFiles) {
            if (file.buildTool() == BuildTool.MAVEN) {
                workingXmlByPath.put(file.filePath(), file.content());
                templateByPath.put(file.filePath(), file);
            }
        }

        DependencyDiscoveryResult effectiveDiscovery = null;
        try {
            effectiveDiscovery = effectiveModelBuilder.buildWithDiagnostics(
                    originalBuildFiles,
                    null,
                    localRepositoryPath
            );
        } catch (IOException ignored) {
            // Effective model info is supplementary for external parent/BOM detection.
        }

        List<AppliedUpgradeResponse> results = new ArrayList<>();

        for (UpgradeProposalInput proposal : proposals) {
            List<ParsedPom> parsedPoms = parseAllPoms(workingXmlByPath);
            Map<String, String> propertyIndex = buildPropertyIndex(parsedPoms);

            List<MatchedDeclaration> rawMatches = locateMatches(
                    parsedPoms,
                    propertyIndex,
                    proposal,
                    effectiveDiscovery
            );

            // Deduplicate identical logical locations (e.g., direct + managed in same file
            // referencing the exact same property).
            List<MatchedDeclaration> candidates = deduplicateByEditTarget(rawMatches);

            if (candidates.isEmpty()) {
                results.add(new AppliedUpgradeResponse(
                        proposal.groupId(),
                        proposal.artifactId(),
                        proposal.targetVersion(),
                        UpgradeApplicationStatus.NOT_FOUND,
                        null,
                        null,
                        VersionControlSource.UNKNOWN,
                        proposal.sourceFile(),
                        proposal.profileId(),
                        null,
                        "No declaration found for " + proposal.groupId() + ":" + proposal.artifactId(),
                        List.of()
                ));
                continue;
            }

            // If we have modifiable candidates alongside non-modifiable shadow entries
            // when no explicit filter narrowed to the non-modifiable one, prefer modifiable
            // only when unambiguous.
            List<MatchedDeclaration> modifiable = candidates.stream()
                    .filter(c -> c.location().modifiable())
                    .toList();

            if (modifiable.isEmpty()) {
                MatchedDeclaration first = candidates.get(0);
                results.add(new AppliedUpgradeResponse(
                        proposal.groupId(),
                        proposal.artifactId(),
                        proposal.targetVersion(),
                        UpgradeApplicationStatus.UNSUPPORTED,
                        first.location().resolvedVersion(),
                        null,
                        first.location().controlSource(),
                        first.location().sourceFile(),
                        first.location().profileId(),
                        first.location().propertyName(),
                        first.location().detail(),
                        candidates.stream().map(MatchedDeclaration::location).toList()
                ));
                continue;
            }

            if (modifiable.size() > 1) {
                results.add(new AppliedUpgradeResponse(
                        proposal.groupId(),
                        proposal.artifactId(),
                        proposal.targetVersion(),
                        UpgradeApplicationStatus.AMBIGUOUS,
                        null,
                        null,
                        VersionControlSource.UNKNOWN,
                        null,
                        null,
                        null,
                        "Multiple modifiable declarations match "
                                + proposal.groupId() + ":" + proposal.artifactId()
                                + ". Specify sourceFile and/or profileId to disambiguate.",
                        candidates.stream().map(MatchedDeclaration::location).toList()
                ));
                continue;
            }

            MatchedDeclaration target = modifiable.get(0);
            DeclarationLocationResponse loc = target.location();

            // Check if a property edit would accidentally affect unrelated dependencies.
            if (target.propertyName() != null) {
                Set<String> affectedArtifacts = findArtifactsUsingProperty(
                        parsedPoms,
                        target.editFile(),
                        target.editProfileId(),
                        target.propertyName()
                );
                String targetKey = proposal.groupId() + ":" + proposal.artifactId();
                if (affectedArtifacts.size() > 1 && affectedArtifacts.contains(targetKey)) {
                    results.add(new AppliedUpgradeResponse(
                            proposal.groupId(),
                            proposal.artifactId(),
                            proposal.targetVersion(),
                            UpgradeApplicationStatus.AMBIGUOUS,
                            loc.resolvedVersion(),
                            null,
                            loc.controlSource(),
                            loc.sourceFile(),
                            loc.profileId(),
                            loc.propertyName(),
                            "Property '${" + target.propertyName() + "}' is shared by multiple dependencies: "
                                    + affectedArtifacts + ". Refusing to silently modify unrelated dependencies.",
                            List.of(loc)
                    ));
                    continue;
                }
            }

            String previousVersion = loc.resolvedVersion() != null
                    ? loc.resolvedVersion()
                    : loc.rawVersionExpression();

            if (Objects.equals(previousVersion, proposal.targetVersion())) {
                results.add(new AppliedUpgradeResponse(
                        proposal.groupId(),
                        proposal.artifactId(),
                        proposal.targetVersion(),
                        UpgradeApplicationStatus.UNCHANGED,
                        previousVersion,
                        proposal.targetVersion(),
                        loc.controlSource(),
                        loc.sourceFile(),
                        loc.profileId(),
                        loc.propertyName(),
                        "Declaration is already at version " + proposal.targetVersion(),
                        List.of(loc)
                ));
                continue;
            }

            String currentXml = workingXmlByPath.get(target.editFile());
            String updatedXml = target.propertyName() != null
                    ? replacePropertyVersion(currentXml, target.editProfileId(), target.propertyName(), proposal.targetVersion())
                    : replaceDependencyVersion(
                            currentXml,
                            target.editProfileId(),
                            target.inDependencyManagement(),
                            proposal.groupId(),
                            proposal.artifactId(),
                            normalizeType(proposal.type()),
                            normalizeClassifier(proposal.classifier()),
                            loc.rawVersionExpression(),
                            proposal.targetVersion()
                    );

            if (updatedXml == null) {
                results.add(new AppliedUpgradeResponse(
                        proposal.groupId(),
                        proposal.artifactId(),
                        proposal.targetVersion(),
                        UpgradeApplicationStatus.UNSUPPORTED,
                        previousVersion,
                        null,
                        loc.controlSource(),
                        loc.sourceFile(),
                        loc.profileId(),
                        loc.propertyName(),
                        "Could not safely locate exact XML version element to modify without risking unrelated edits.",
                        List.of(loc)
                ));
                continue;
            }

            workingXmlByPath.put(target.editFile(), updatedXml);
            results.add(new AppliedUpgradeResponse(
                    proposal.groupId(),
                    proposal.artifactId(),
                    proposal.targetVersion(),
                    UpgradeApplicationStatus.APPLIED,
                    previousVersion,
                    proposal.targetVersion(),
                    loc.controlSource(),
                    loc.sourceFile(),
                    loc.profileId(),
                    loc.propertyName(),
                    "Updated " + loc.controlSource() + " in " + target.editFile()
                            + (loc.propertyName() != null ? " (property '" + loc.propertyName() + "')" : "")
                            + (loc.profileId() != null ? " (profile '" + loc.profileId() + "')" : ""),
                    List.of(loc)
            ));
        }

        List<BuildFileContent> updatedFiles = new ArrayList<>();
        for (BuildFileContent original : originalBuildFiles) {
            if (original.buildTool() == BuildTool.MAVEN) {
                String updatedContent = workingXmlByPath.get(original.filePath());
                updatedFiles.add(new BuildFileContent(
                        original.fileName(),
                        original.filePath(),
                        original.buildTool(),
                        original.role(),
                        updatedContent
                ));
            } else {
                updatedFiles.add(original);
            }
        }

        return new UpdateResult(List.copyOf(updatedFiles), List.copyOf(results));
    }

    private List<MatchedDeclaration> locateMatches(
            List<ParsedPom> parsedPoms,
            Map<String, String> globalPropertyIndex,
            UpgradeProposalInput proposal,
            DependencyDiscoveryResult effectiveDiscovery
    ) {
        String desiredType = normalizeType(proposal.type());
        String desiredClassifier = normalizeClassifier(proposal.classifier());
        List<MatchedDeclaration> matches = new ArrayList<>();

        for (ParsedPom pom : parsedPoms) {
            if (proposal.sourceFile() != null && !proposal.sourceFile().isBlank()
                    && !normalizePath(proposal.sourceFile()).equals(normalizePath(pom.sourceFile()))) {
                continue;
            }

            for (RawDepDecl dep : pom.declarations()) {
                if (proposal.profileId() != null && !proposal.profileId().isBlank()
                        && !proposal.profileId().equals(dep.profileId())) {
                    continue;
                }
                if (!matchesCoordinates(dep, pom, globalPropertyIndex, proposal.groupId(), proposal.artifactId(), desiredType, desiredClassifier)) {
                    continue;
                }

                if (dep.version() == null) {
                    // Version omitted in <dependency>; try to find controlling managed declaration.
                    MatchedDeclaration managed = resolveOmittedVersion(
                            dep,
                            pom,
                            parsedPoms,
                            globalPropertyIndex,
                            effectiveDiscovery
                    );
                    if (managed != null) {
                        matches.add(managed);
                    }
                    continue;
                }

                Matcher propMatcher = SINGLE_PROPERTY_PATTERN.matcher(dep.version().trim());
                if (propMatcher.matches()) {
                    String propName = propMatcher.group(1).trim();
                    PropertyLocation propLoc = findPropertyLocation(pom, dep.profileId(), propName, parsedPoms);
                    if (propLoc != null) {
                        VersionControlSource source = propLoc.profileId() != null
                                ? VersionControlSource.PROFILE_PROPERTY
                                : VersionControlSource.PROPERTY;
                        matches.add(new MatchedDeclaration(
                                new DeclarationLocationResponse(
                                        propLoc.sourceFile(),
                                        source,
                                        propLoc.profileId(),
                                        propName,
                                        dep.version(),
                                        propLoc.value(),
                                        true,
                                        "Version controlled by property '${" + propName + "}' in " + propLoc.sourceFile()
                                ),
                                propLoc.sourceFile(),
                                propLoc.profileId(),
                                false,
                                propName
                        ));
                    } else {
                        matches.add(new MatchedDeclaration(
                                new DeclarationLocationResponse(
                                        pom.sourceFile(),
                                        VersionControlSource.PROPERTY,
                                        dep.profileId(),
                                        propName,
                                        dep.version(),
                                        null,
                                        false,
                                        "Property '${" + propName + "}' is not defined in the local project snapshot (external parent or CLI property)."
                                ),
                                pom.sourceFile(),
                                dep.profileId(),
                                dep.inDependencyManagement(),
                                propName
                        ));
                    }
                    continue;
                }

                VersionControlSource source;
                if (dep.profileId() != null) {
                    source = dep.inDependencyManagement()
                            ? VersionControlSource.PROFILE_DEPENDENCY_MANAGEMENT
                            : VersionControlSource.PROFILE_DIRECT_DEPENDENCY;
                } else {
                    source = dep.inDependencyManagement()
                            ? VersionControlSource.DEPENDENCY_MANAGEMENT
                            : VersionControlSource.DIRECT_DEPENDENCY;
                }

                matches.add(new MatchedDeclaration(
                        new DeclarationLocationResponse(
                                pom.sourceFile(),
                                source,
                                dep.profileId(),
                                null,
                                dep.version(),
                                dep.version(),
                                true,
                                "Version declared directly in " + pom.sourceFile()
                        ),
                        pom.sourceFile(),
                        dep.profileId(),
                        dep.inDependencyManagement(),
                        null
                ));
            }
        }

        // If no local declaration was found with a matching sourceFile/profileId, check
        // effective dependencyManagement for external parent POM or imported BOM.
        if (matches.isEmpty() && effectiveDiscovery != null) {
            for (ManagedDependency managed : effectiveDiscovery.managedDependencies()) {
                if (proposal.sourceFile() != null && !proposal.sourceFile().isBlank()
                        && !normalizePath(proposal.sourceFile()).equals(normalizePath(managed.sourceFile()))) {
                    continue;
                }
                if (proposal.groupId().equals(managed.groupId())
                        && proposal.artifactId().equals(managed.artifactId())) {
                    VersionControlSource src = mapManagementSource(managed.managementSource());
                    matches.add(new MatchedDeclaration(
                            new DeclarationLocationResponse(
                                    managed.sourceFile(),
                                    src,
                                    null,
                                    null,
                                    managed.version(),
                                    managed.version(),
                                    false,
                                    "Managed externally via " + managed.managementSource()
                                            + "; refusing to silently modify inherited or BOM-managed version."
                            ),
                            managed.sourceFile(),
                            null,
                            true,
                            null
                    ));
                    break;
                }
            }
        }

        return matches;
    }

    private MatchedDeclaration resolveOmittedVersion(
            RawDepDecl dep,
            ParsedPom ownerPom,
            List<ParsedPom> parsedPoms,
            Map<String, String> globalPropertyIndex,
            DependencyDiscoveryResult effectiveDiscovery
    ) {
        // 1. Check local dependencyManagement in owner POM or any ancestor POM in snapshot.
        for (ParsedPom pom : parsedPoms) {
            for (RawDepDecl candidate : pom.declarations()) {
                if (!candidate.inDependencyManagement() || candidate.version() == null) {
                    continue;
                }
                if (Objects.equals(dep.groupId(), candidate.groupId())
                        && Objects.equals(dep.artifactId(), candidate.artifactId())) {
                    Matcher propMatcher = SINGLE_PROPERTY_PATTERN.matcher(candidate.version().trim());
                    if (propMatcher.matches()) {
                        String propName = propMatcher.group(1).trim();
                        PropertyLocation propLoc = findPropertyLocation(pom, candidate.profileId(), propName, parsedPoms);
                        if (propLoc != null) {
                            VersionControlSource src = propLoc.profileId() != null
                                    ? VersionControlSource.PROFILE_PROPERTY
                                    : VersionControlSource.PROPERTY;
                            return new MatchedDeclaration(
                                    new DeclarationLocationResponse(
                                            propLoc.sourceFile(),
                                            src,
                                            propLoc.profileId(),
                                            propName,
                                            candidate.version(),
                                            propLoc.value(),
                                            true,
                                            "Version managed in " + pom.sourceFile()
                                                    + " via property '${" + propName + "}' in " + propLoc.sourceFile()
                                    ),
                                    propLoc.sourceFile(),
                                    propLoc.profileId(),
                                    false,
                                    propName
                            );
                        }
                    }
                    VersionControlSource src = pom.sourceFile().equals(ownerPom.sourceFile())
                            ? VersionControlSource.DEPENDENCY_MANAGEMENT
                            : VersionControlSource.PARENT_POM;
                    return new MatchedDeclaration(
                            new DeclarationLocationResponse(
                                    pom.sourceFile(),
                                    src,
                                    candidate.profileId(),
                                    null,
                                    candidate.version(),
                                    resolveSimple(candidate.version(), pom, globalPropertyIndex),
                                    true,
                                    "Version managed in " + pom.sourceFile() + " <dependencyManagement>"
                            ),
                            pom.sourceFile(),
                            candidate.profileId(),
                            true,
                            null
                    );
                }
            }
        }

        // 2. Check effective model provenance for imported BOM or external parent POM.
        if (effectiveDiscovery != null) {
            for (ManagedDependency managed : effectiveDiscovery.managedDependencies()) {
                if (ownerPom.sourceFile().equals(managed.sourceFile())
                        && Objects.equals(dep.groupId(), managed.groupId())
                        && Objects.equals(dep.artifactId(), managed.artifactId())) {
                    VersionControlSource src = mapManagementSource(managed.managementSource());
                    return new MatchedDeclaration(
                            new DeclarationLocationResponse(
                                    ownerPom.sourceFile(),
                                    src,
                                    dep.profileId(),
                                    null,
                                    managed.version(),
                                    managed.version(),
                                    false,
                                    "Version is controlled by " + managed.managementSource()
                                            + " and cannot be modified safely in " + ownerPom.sourceFile()
                                            + ". Refusing to silently override."
                            ),
                            ownerPom.sourceFile(),
                            dep.profileId(),
                            false,
                            null
                    );
                }
            }
        }

        return new MatchedDeclaration(
                new DeclarationLocationResponse(
                        ownerPom.sourceFile(),
                        VersionControlSource.UNKNOWN,
                        dep.profileId(),
                        null,
                        null,
                        null,
                        false,
                        "Dependency version is omitted in " + ownerPom.sourceFile()
                                + " and its controlling declaration could not be found in the project snapshot."
                ),
                ownerPom.sourceFile(),
                dep.profileId(),
                false,
                null
        );
    }

    private PropertyLocation findPropertyLocation(
            ParsedPom ownerPom,
            String profileId,
            String propertyName,
            List<ParsedPom> parsedPoms
    ) {
        if (profileId != null) {
            Map<String, String> profileProps = ownerPom.profileProperties().get(profileId);
            if (profileProps != null && profileProps.containsKey(propertyName)) {
                return new PropertyLocation(ownerPom.sourceFile(), profileId, profileProps.get(propertyName));
            }
        }
        if (ownerPom.properties().containsKey(propertyName)) {
            return new PropertyLocation(ownerPom.sourceFile(), null, ownerPom.properties().get(propertyName));
        }
        // Check other POMs in snapshot (e.g., local parent POM).
        for (ParsedPom pom : parsedPoms) {
            if (pom.sourceFile().equals(ownerPom.sourceFile())) {
                continue;
            }
            if (pom.properties().containsKey(propertyName)) {
                return new PropertyLocation(pom.sourceFile(), null, pom.properties().get(propertyName));
            }
        }
        return null;
    }

    private Set<String> findArtifactsUsingProperty(
            List<ParsedPom> parsedPoms,
            String editFile,
            String editProfileId,
            String propertyName
    ) {
        String placeholder = "${" + propertyName + "}";
        Set<String> artifacts = new LinkedHashSet<>();
        for (ParsedPom pom : parsedPoms) {
            if (editProfileId != null && !pom.sourceFile().equals(editFile)) {
                continue;
            }
            for (RawDepDecl dep : pom.declarations()) {
                if (editProfileId != null && !editProfileId.equals(dep.profileId())) {
                    continue;
                }
                if (dep.version() != null && dep.version().trim().equals(placeholder)) {
                    artifacts.add(dep.groupId() + ":" + dep.artifactId());
                }
            }
        }
        return artifacts;
    }

    private List<MatchedDeclaration> deduplicateByEditTarget(List<MatchedDeclaration> matches) {
        Map<String, MatchedDeclaration> unique = new LinkedHashMap<>();
        for (MatchedDeclaration match : matches) {
            DeclarationLocationResponse loc = match.location();
            String key = String.join("|",
                    Objects.toString(match.editFile(), ""),
                    Objects.toString(match.editProfileId(), ""),
                    Objects.toString(match.propertyName(), ""),
                    match.propertyName() != null ? "PROP" : String.valueOf(match.inDependencyManagement()),
                    Objects.toString(loc.rawVersionExpression(), ""),
                    String.valueOf(loc.modifiable())
            );
            unique.putIfAbsent(key, match);
        }
        return List.copyOf(unique.values());
    }

    private String replacePropertyVersion(
            String xml,
            String profileId,
            String propertyName,
            String newVersion
    ) {
        String scope = profileId != null ? extractProfileBlock(xml, profileId) : xml;
        if (scope == null) {
            return null;
        }

        String quotedName = Pattern.quote(propertyName);
        Pattern propsBlockPattern = Pattern.compile(
                "(<properties\\b[^>]*>)(.*?)(</properties>)",
                Pattern.DOTALL
        );
        Matcher propsMatcher = propsBlockPattern.matcher(scope);
        while (propsMatcher.find()) {
            String inner = propsMatcher.group(2);
            Pattern propTag = Pattern.compile(
                    "(<" + quotedName + "\\b[^>]*>)([^<]*)(</" + quotedName + "\\s*>)"
            );
            Matcher propMatcher = propTag.matcher(inner);
            if (propMatcher.find()) {
                String replacedInner = propMatcher.replaceFirst(
                        Matcher.quoteReplacement(propMatcher.group(1) + newVersion + propMatcher.group(3))
                );
                String replacedBlock = propsMatcher.group(1) + replacedInner + propsMatcher.group(3);
                String replacedScope = scope.substring(0, propsMatcher.start())
                        + replacedBlock
                        + scope.substring(propsMatcher.end());
                return replaceScopeInXml(xml, scope, replacedScope);
            }
        }
        return null;
    }

    private String replaceDependencyVersion(
            String xml,
            String profileId,
            boolean inDependencyManagement,
            String groupId,
            String artifactId,
            String type,
            String classifier,
            String expectedRawVersion,
            String newVersion
    ) {
        String scope = profileId != null ? extractProfileBlock(xml, profileId) : xml;
        if (scope == null) {
            return null;
        }

        Pattern depPattern = Pattern.compile("(<dependency\\b[^>]*>)(.*?)(</dependency\\s*>)", Pattern.DOTALL);
        Matcher matcher = depPattern.matcher(scope);
        while (matcher.find()) {
            int start = matcher.start();
            boolean insideMgmt = isInsideTag(scope, start, "dependencyManagement");
            boolean insideProfile = isInsideTag(scope, start, "profile");
            if (profileId == null && insideProfile) {
                continue;
            }
            if (insideMgmt != inDependencyManagement) {
                continue;
            }

            String inner = matcher.group(2);
            String g = extractTagText(inner, "groupId");
            String a = extractTagText(inner, "artifactId");
            String v = extractTagText(inner, "version");
            String t = normalizeType(extractTagText(inner, "type"));
            String c = normalizeClassifier(extractTagText(inner, "classifier"));

            if (groupId.equals(g)
                    && artifactId.equals(a)
                    && type.equals(t)
                    && classifier.equals(c)
                    && Objects.equals(expectedRawVersion, v)) {
                Pattern versionPattern = Pattern.compile("(<version\\b[^>]*>)([^<]*)(</version\\s*>)");
                Matcher vm = versionPattern.matcher(inner);
                if (!vm.find()) {
                    return null;
                }
                String replacedInner = vm.replaceFirst(
                        Matcher.quoteReplacement(vm.group(1) + newVersion + vm.group(3))
                );
                String replacedDep = matcher.group(1) + replacedInner + matcher.group(3);
                String replacedScope = scope.substring(0, start)
                        + replacedDep
                        + scope.substring(matcher.end());
                return replaceScopeInXml(xml, scope, replacedScope);
            }
        }
        return null;
    }

    private String extractProfileBlock(String xml, String profileId) {
        Pattern profilePattern = Pattern.compile("(<profile\\b[^>]*>.*?</profile\\s*>)", Pattern.DOTALL);
        Matcher matcher = profilePattern.matcher(xml);
        while (matcher.find()) {
            String block = matcher.group(1);
            String id = extractTagText(block, "id");
            if (profileId.equals(id)) {
                return block;
            }
        }
        return null;
    }

    private String replaceScopeInXml(String xml, String oldScope, String newScope) {
        if (xml.equals(oldScope)) {
            return newScope;
        }
        int idx = xml.indexOf(oldScope);
        if (idx < 0) {
            return null;
        }
        return xml.substring(0, idx) + newScope + xml.substring(idx + oldScope.length());
    }

    private boolean isInsideTag(String xml, int position, String tagName) {
        String before = xml.substring(0, position);
        int lastOpen = before.lastIndexOf("<" + tagName);
        if (lastOpen < 0) {
            return false;
        }
        int lastClose = before.lastIndexOf("</" + tagName + ">");
        return lastOpen > lastClose;
    }

    private String extractTagText(String xmlFragment, String tagName) {
        Pattern pattern = Pattern.compile("<" + Pattern.quote(tagName) + "\\b[^>]*>([^<]*)</" + Pattern.quote(tagName) + "\\s*>");
        Matcher matcher = pattern.matcher(xmlFragment);
        if (!matcher.find()) {
            return null;
        }
        String value = matcher.group(1).trim();
        return value.isEmpty() ? null : value;
    }

    private List<ParsedPom> parseAllPoms(Map<String, String> xmlByPath) throws IOException {
        List<ParsedPom> poms = new ArrayList<>();
        for (Map.Entry<String, String> entry : xmlByPath.entrySet()) {
            poms.add(parsePom(entry.getKey(), entry.getValue()));
        }
        return poms;
    }

    private ParsedPom parsePom(String sourceFile, String xmlContent) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);

            DocumentBuilder builder = factory.newDocumentBuilder();
            Document doc = builder.parse(new InputSource(new StringReader(xmlContent)));
            Element root = doc.getDocumentElement();

            Map<String, String> props = readProperties(root);
            List<RawDepDecl> declarations = new ArrayList<>();
            readDependencies(getDirectChild(root, "dependencies"), null, false, declarations);
            Element dm = getDirectChild(root, "dependencyManagement");
            if (dm != null) {
                readDependencies(getDirectChild(dm, "dependencies"), null, true, declarations);
            }

            Map<String, Map<String, String>> profileProps = new LinkedHashMap<>();
            Element profilesEl = getDirectChild(root, "profiles");
            if (profilesEl != null) {
                NodeList profileNodes = profilesEl.getChildNodes();
                for (int i = 0; i < profileNodes.getLength(); i++) {
                    if (!(profileNodes.item(i) instanceof Element profileEl)
                            || !"profile".equals(localName(profileEl))) {
                        continue;
                    }
                    String profileId = childText(profileEl, "id");
                    if (profileId == null) {
                        continue;
                    }
                    profileProps.put(profileId, readProperties(profileEl));
                    readDependencies(getDirectChild(profileEl, "dependencies"), profileId, false, declarations);
                    Element pdm = getDirectChild(profileEl, "dependencyManagement");
                    if (pdm != null) {
                        readDependencies(getDirectChild(pdm, "dependencies"), profileId, true, declarations);
                    }
                }
            }

            return new ParsedPom(sourceFile, props, profileProps, declarations);
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException("Unable to parse Maven POM: " + sourceFile, e);
        }
    }

    private void readDependencies(
            Element dependenciesEl,
            String profileId,
            boolean inDependencyManagement,
            List<RawDepDecl> target
    ) {
        if (dependenciesEl == null) {
            return;
        }
        NodeList children = dependenciesEl.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (!(node instanceof Element depEl) || !"dependency".equals(localName(depEl))) {
                continue;
            }
            String groupId = childText(depEl, "groupId");
            String artifactId = childText(depEl, "artifactId");
            if (groupId == null || artifactId == null) {
                continue;
            }
            target.add(new RawDepDecl(
                    groupId,
                    artifactId,
                    childText(depEl, "version"),
                    normalizeType(childText(depEl, "type")),
                    normalizeClassifier(childText(depEl, "classifier")),
                    profileId,
                    inDependencyManagement
            ));
        }
    }

    private Map<String, String> readProperties(Element parent) {
        Map<String, String> props = new LinkedHashMap<>();
        Element propsEl = getDirectChild(parent, "properties");
        if (propsEl == null) {
            return props;
        }
        NodeList children = propsEl.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (children.item(i) instanceof Element el) {
                String value = el.getTextContent().trim();
                if (!value.isEmpty()) {
                    props.put(localName(el), value);
                }
            }
        }
        return props;
    }

    private Map<String, String> buildPropertyIndex(List<ParsedPom> poms) {
        Map<String, String> index = new LinkedHashMap<>();
        for (ParsedPom pom : poms) {
            index.putAll(pom.properties());
        }
        return index;
    }

    private boolean matchesCoordinates(
            RawDepDecl dep,
            ParsedPom pom,
            Map<String, String> globalProps,
            String groupId,
            String artifactId,
            String type,
            String classifier
    ) {
        String g = resolveSimple(dep.groupId(), pom, globalProps);
        String a = resolveSimple(dep.artifactId(), pom, globalProps);
        return groupId.equals(g)
                && artifactId.equals(a)
                && type.equals(dep.type())
                && classifier.equals(dep.classifier());
    }

    private String resolveSimple(String value, ParsedPom pom, Map<String, String> globalProps) {
        if (value == null || !value.contains("${")) {
            return value;
        }
        Matcher m = SINGLE_PROPERTY_PATTERN.matcher(value.trim());
        if (m.matches()) {
            String key = m.group(1).trim();
            if (pom.properties().containsKey(key)) {
                return pom.properties().get(key);
            }
            if (globalProps.containsKey(key)) {
                return globalProps.get(key);
            }
        }
        return value;
    }

    private VersionControlSource mapManagementSource(String managementSource) {
        if (managementSource == null) {
            return VersionControlSource.UNKNOWN;
        }
        return switch (managementSource) {
            case "LOCAL" -> VersionControlSource.DEPENDENCY_MANAGEMENT;
            case "PARENT_POM" -> VersionControlSource.PARENT_POM;
            case "IMPORTED_BOM" -> VersionControlSource.IMPORTED_BOM;
            default -> VersionControlSource.UNKNOWN;
        };
    }

    private Element getDirectChild(Element parent, String childName) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (children.item(i) instanceof Element el && childName.equals(localName(el))) {
                return el;
            }
        }
        return null;
    }

    private String childText(Element parent, String childName) {
        Element el = getDirectChild(parent, childName);
        if (el == null) {
            return null;
        }
        String text = el.getTextContent().trim();
        return text.isEmpty() ? null : text;
    }

    private String localName(Element el) {
        return el.getLocalName() != null ? el.getLocalName() : el.getTagName();
    }

    private String normalizeType(String type) {
        return (type == null || type.isBlank()) ? "jar" : type.trim();
    }

    private String normalizeClassifier(String classifier) {
        return classifier == null ? "" : classifier.trim();
    }

    private String normalizePath(String path) {
        return Path.of(path).normalize().toString().replace('\\', '/');
    }

    public record UpdateResult(
            List<BuildFileContent> updatedBuildFiles,
            List<AppliedUpgradeResponse> upgradeResults
    ) {
    }

    private record ParsedPom(
            String sourceFile,
            Map<String, String> properties,
            Map<String, Map<String, String>> profileProperties,
            List<RawDepDecl> declarations
    ) {
    }

    private record RawDepDecl(
            String groupId,
            String artifactId,
            String version,
            String type,
            String classifier,
            String profileId,
            boolean inDependencyManagement
    ) {
    }

    private record PropertyLocation(
            String sourceFile,
            String profileId,
            String value
    ) {
    }

    private record MatchedDeclaration(
            DeclarationLocationResponse location,
            String editFile,
            String editProfileId,
            boolean inDependencyManagement,
            String propertyName
    ) {
    }
}
