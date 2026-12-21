package io.github.hakjuoh.protege_mcp.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.hakjuoh.protege_mcp.chat.ChatUsage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

import io.github.hakjuoh.protege_mcp.tools.ProjectPolicyRegistrySync;

/** Headless tests for the UI-only responsibilities left in {@link ChatView}. */
class ChatViewTest {

    @Test
    void messageComposerExposesAnAccessibleName() throws Exception {
        onEdt(() -> {
            ChatView view = bareInstance();
            setField(view, "providerControls", view.buildProviderControls(List.of()));
            setField(view, "statusLabel", new javax.swing.JLabel());
            setField(view, "workingLabel", new javax.swing.JLabel());
            setField(view, "usageLabel", new javax.swing.JLabel());

            Method build = ChatView.class.getDeclaredMethod("buildInputBar");
            build.setAccessible(true);
            build.invoke(view);
            Field inputField = ChatView.class.getDeclaredField("input");
            inputField.setAccessible(true);
            javax.swing.JTextArea composer = (javax.swing.JTextArea) inputField.get(view);
            assertEquals("Message composer", composer.getAccessibleContext().getAccessibleName());
            assertEquals(3, composer.getRows());
            assertEquals(40, composer.getColumns());

            Field controllerField = ChatView.class.getDeclaredField("attachmentController");
            controllerField.setAccessible(true);
            ((ChatAttachmentController) controllerField.get(view)).dispose();
            return null;
        });
    }

    @Test
    void explorerSaveOntologyIntoProjectDelegatesWithoutSelfRecursion(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) throws Exception {
        org.semanticweb.owlapi.model.OWLOntology ontology =
                org.semanticweb.owlapi.apibinding.OWLManager.createOWLOntologyManager()
                        .createOntology();
        onEdt(() -> {
            ChatView view = bareInstance();
            ProjectExplorerPanel.Listener listener = view.buildProjectExplorerListener();
            listener.saveOntologyIntoProject(null, null);
            listener.saveOntologyIntoProject(ontology, temp);
            return null;
        });
    }

    @Test
    void externalOntologySaveTargetCannotEscapeProject(@org.junit.jupiter.api.io.TempDir
            java.nio.file.Path temp) throws Exception {
        java.nio.file.Path root = java.nio.file.Files.createDirectory(temp.resolve("project"));
        java.nio.file.Path outside = java.nio.file.Files.createDirectory(temp.resolve("outside"));
        assertEquals(root.toRealPath().resolve("nested/ontology.owl"), ChatView.secureProjectSavePath(
                root, root.resolve("nested/ontology.owl")));
        assertThrows(IllegalArgumentException.class,
                () -> ChatView.secureProjectSavePath(root, outside.resolve("ontology.owl")));

        java.nio.file.Path link = root.resolve("linked-outside");
        java.nio.file.Files.createSymbolicLink(link, outside);
        assertThrows(IllegalArgumentException.class,
                () -> ChatView.secureProjectSavePath(root, link.resolve("ontology.owl")));
    }

    @Test
    void formatUsageDelegatesToTheSharedChatFormatter() throws Exception {
        Method method = ChatView.class.getDeclaredMethod("formatUsage", ChatUsage.class);
        method.setAccessible(true);

        assertEquals(
                "tokens: 100 in / 40 out   ", method.invoke(null, new ChatUsage(100, 40, 0, null)));
        assertEquals("tokens: ? in / ? out   ", method.invoke(null, ChatUsage.unknown()));
        assertTrue(
                ((String) method.invoke(null, new ChatUsage(100, 40, 25, 0.12345)))
                        .contains("$0.1235"));
        assertFalse(
                ((String) method.invoke(null, new ChatUsage(100, 40, 0, null))).contains("cached"));
    }

    @Test
    void attachmentControllerWiringReportsErrorsInTranscript() throws Exception {
        onEdt(
                () -> {
                    ChatTranscriptPane transcript = new ChatTranscriptPane(() -> false);
                    ChatView view = bareInstance();
                    setField(view, "transcript", transcript);
                    ChatAttachmentController controller =
                            view.buildAttachmentController(new javax.swing.JTextArea());
                    try {
                        assertFalse(
                                controller.attachFiles(
                                        List.of(
                                                new java.io.File(
                                                        "missing-attachment-for-chat-view-test"))));
                        assertTrue(
                                transcript.getText().contains("Cannot attach non-file path:"));
                    } finally {
                        controller.dispose();
                    }
                    return null;
                });
    }

    @Test
    void turnControllerHostAdapterUpdatesSwingComponentsOnTheEdt() throws Exception {
        onEdt(
                () -> {
                    ChatView view = bareInstance();
                    ChatTranscriptPane transcript = new ChatTranscriptPane(() -> false);
                    javax.swing.JLabel usage = new javax.swing.JLabel();
                    javax.swing.JLabel working = new javax.swing.JLabel();
                    setField(view, "transcript", transcript);
                    setField(view, "usageLabel", usage);
                    setField(view, "workingLabel", working);

                    Method build = ChatView.class.getDeclaredMethod("buildTurnController");
                    build.setAccessible(true);
                    ChatTurnController controller = (ChatTurnController) build.invoke(view);
                    Field hostField = ChatTurnController.class.getDeclaredField("host");
                    hostField.setAccessible(true);
                    ChatTurnController.Host host =
                            (ChatTurnController.Host) hostField.get(controller);

                    host.append(ChatTranscriptPane.Kind.SYSTEM, "adapter\n");
                    host.showUsage(new ChatUsage(3, 2, 0, null), false);
                    host.showWorkingSeconds(4);

                    assertTrue(transcript.getText().contains("adapter"));
                    assertEquals("tokens: 3 in / 2 out   ", usage.getText());
                    assertTrue(working.getText().contains("4s"));
                    controller.dispose();
                    return null;
                });
    }

    @Test
    void formatOntologyLabelFormatsNamedAndAnonymousOntologies() throws Exception {
        org.semanticweb.owlapi.model.OWLOntologyManager man = org.semanticweb.owlapi.apibinding.OWLManager.createOWLOntologyManager();
        org.semanticweb.owlapi.model.OWLOntology named = man.createOntology(org.semanticweb.owlapi.model.IRI.create("https://example.org/my-ontology"));
        assertEquals("[Unsaved] my-ontology · In-memory", ChatView.formatOntologyLabel(null, named));

        org.semanticweb.owlapi.model.OWLOntology anon = man.createOntology();
        assertEquals("[Unsaved] Anonymous Ontology · In-memory", ChatView.formatOntologyLabel(null, anon));
        assertEquals("None", ChatView.formatOntologyLabel(null, null));
    }

    @Test
    void formatPolicyBadgeReportsNoneWhenNoPolicyLoaded() throws Exception {
        org.semanticweb.owlapi.model.OWLOntologyManager man = org.semanticweb.owlapi.apibinding.OWLManager.createOWLOntologyManager();
        org.semanticweb.owlapi.model.OWLOntology ont = man.createOntology(org.semanticweb.owlapi.model.IRI.create("https://example.org/test"));
        assertEquals("Policy: None", ChatView.formatPolicyBadge(null, ont));
        assertEquals("Policy: None", ChatView.formatPolicyBadge(
                (org.protege.editor.owl.model.OWLModelManager) null,
                (org.semanticweb.owlapi.model.OWLOntology) null));
    }

    @Test
    void escapeHtmlNeutralizesDynamicTooltipMarkup() {
        assertEquals("&lt;img src=&quot;x&quot;&gt;&amp;&#39;",
                ChatView.escapeHtml("<img src=\"x\">&'"));
    }

    @Test
    void registryPreviewExplainsReplacementAndSkippedBindings() {
        ProjectPolicyRegistrySync.Preview preview = new ProjectPolicyRegistrySync.Preview(
                true, 2, List.of(java.util.Map.of("id", "ebi")),
                List.of("bioportal (OntoPortal requires a credential binding)"));

        java.nio.file.Path target = java.nio.file.Path.of("/project/.protege-mcp/project.yaml");
        String message = ChatView.formatPolicySyncPreview(preview, target);
        assertTrue(message.contains("Current policy providers: 2"));
        assertTrue(message.contains("Configured providers to apply: 1"));
        assertTrue(message.contains("bioportal"));
        assertTrue(message.contains(target.toString()));
        assertTrue(message.contains("Other policy sections are not changed"));
    }

    @Test
    void policySyncButtonIsDisabledUntilPolicySnapshotIsReady() throws Exception {
        onEdt(() -> {
            ChatView view = bareInstance();
            javax.swing.JButton button = new javax.swing.JButton();
            setField(view, "policySyncButton", button);

            Method update = ChatView.class.getDeclaredMethod("updatePolicySyncButton");
            update.setAccessible(true);
            update.invoke(view);

            assertFalse(button.isEnabled());
            assertEquals("", button.getText());
            assertNotNull(button.getIcon());
            return null;
        });
    }

    @Test
    void formatPolicyBadgeFormatsSingularAndPluralIssues(@org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) throws Exception {
        java.nio.file.Path projectDir = tempDir.resolve("my-proj");
        java.nio.file.Files.createDirectories(projectDir.resolve(".protege-mcp"));
        java.nio.file.Path doc = projectDir.resolve("ontology.ttl");
        java.nio.file.Files.writeString(doc, "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n<https://example.org/ontology> a owl:Ontology .\n");

        // Write invalid policy with 1 issue (missing version)
        java.nio.file.Files.writeString(projectDir.resolve(".protege-mcp/project.yaml"), "external_terms:\n  providers: []\n");

        org.semanticweb.owlapi.model.OWLOntologyManager man = org.semanticweb.owlapi.apibinding.OWLManager.createOWLOntologyManager();
        org.semanticweb.owlapi.model.OWLOntology ont = man.loadOntologyFromOntologyDocument(doc.toFile());

        org.protege.editor.owl.model.inference.ProtegeOWLReasonerInfo info =
                (org.protege.editor.owl.model.inference.ProtegeOWLReasonerInfo) java.lang.reflect.Proxy.newProxyInstance(
                        ChatViewTest.class.getClassLoader(),
                        new Class<?>[] { org.protege.editor.owl.model.inference.ProtegeOWLReasonerInfo.class },
                        (proxy, method, args) -> switch (method.getName()) {
                            case "getReasonerName" -> "HermiT";
                            case "getReasonerId" -> "HermiT";
                            default -> null;
                        });
        org.protege.editor.owl.model.inference.OWLReasonerManager rm = (org.protege.editor.owl.model.inference.OWLReasonerManager) java.lang.reflect.Proxy.newProxyInstance(
                org.protege.editor.owl.model.inference.OWLReasonerManager.class.getClassLoader(),
                new Class<?>[] { org.protege.editor.owl.model.inference.OWLReasonerManager.class },
                (proxy, method, args) -> {
                    if ("getInstalledReasonerFactories".equals(method.getName())) {
                        return java.util.Set.of(info);
                    }
                    return null;
                });

        org.protege.editor.owl.model.OWLModelManager mm = (org.protege.editor.owl.model.OWLModelManager) java.lang.reflect.Proxy.newProxyInstance(
                org.protege.editor.owl.model.OWLModelManager.class.getClassLoader(),
                new Class<?>[] { org.protege.editor.owl.model.OWLModelManager.class },
                (proxy, method, args) -> {
                    if ("getOWLOntologyManager".equals(method.getName())) {
                        return man;
                    }
                    if ("getActiveOntology".equals(method.getName())) {
                        return ont;
                    }
                    if ("getOWLReasonerManager".equals(method.getName())) {
                        return rm;
                    }
                    return null;
                });

        String badge = ChatView.formatPolicyBadge(mm, ont);
        assertEquals("Policy: Invalid (1 issue)", badge);

        // Write valid policy fixture
        io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures.writePolicy(
                projectDir.resolve(".protege-mcp/project.yaml"),
                io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures.minimalPolicy("my-proj", "https://example.org/ontology")
                        + "reasoning:\n  reasoner: HermiT\n");
        assertEquals("Policy: >=0.9.0 (Valid)", ChatView.formatPolicyBadge(mm, ont));
        io.github.hakjuoh.protege_mcp.policy.ProjectPolicy valid =
                io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.load(
                        null, doc, "https://example.org/ontology", List.of("HermiT"));
        assertEquals("Policy: >=0.9.0 (Warning: 1)", ChatView.formatPolicyBadgeWithIssues(valid,
                List.of(new io.github.hakjuoh.protege_mcp.policy.PolicyIssue("warning",
                        "provider_origin_unbound", "external_terms.providers[0]",
                        "Registry binding is missing"))));
        // Non-warning owner issues must not flip a valid policy to Warning (issue #73).
        assertEquals("Policy: >=0.9.0 (Valid)", ChatView.formatPolicyBadgeWithIssues(valid,
                List.of(new io.github.hakjuoh.protege_mcp.policy.PolicyIssue("error",
                        "owner_side_error", "external_terms.providers",
                        "Owner configuration error"))));

        onEdt(() -> {
            ChatView view = bareInstance();
            javax.swing.JButton button = new javax.swing.JButton();
            setField(view, "policySyncButton", button);
            setField(view, "policySnapshot", policySnapshot(valid, false));
            Method update = ChatView.class.getDeclaredMethod("updatePolicySyncButton");
            update.setAccessible(true);
            update.invoke(view);

            assertFalse(button.isEnabled());
            assertEquals("", button.getText());
            assertNotNull(button.getIcon());
            assertTrue(button.getToolTipText().contains("already matches"));

            setField(view, "policySnapshot", policySnapshot(valid, false,
                    List.of("private-ols (not applicable)")));
            update.invoke(view);
            assertFalse(button.isEnabled());
            assertTrue(button.getToolTipText().contains("1 saved Preference binding(s) were skipped"));

            setField(view, "policySnapshot", policySnapshot(valid, true));
            update.invoke(view);
            assertTrue(button.isEnabled());
            return null;
        });
    }

    @Test
    void policySnapshotGuardRejectsSelectionChangeAndDisposedView() throws Exception {
        ChatView view = bareInstance();
        java.util.concurrent.ExecutorService loader =
                java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            setField(view, "policyLoader", loader);
            setField(view, "policyRefreshGeneration", new java.util.concurrent.atomic.AtomicLong());
            setField(view, "policySelectionEpoch", new java.util.concurrent.atomic.AtomicLong());
            Object snapshot = policySnapshot(
                    io.github.hakjuoh.protege_mcp.policy.ProjectPolicy.notFound(), true);
            Class<?> snapshotType = snapshot.getClass();
            setField(view, "policySnapshot", snapshot);
            Method guard = ChatView.class.getDeclaredMethod(
                    "isCurrentPolicySnapshot", snapshotType);
            guard.setAccessible(true);

            assertTrue((Boolean) guard.invoke(view, snapshot));

            // A freshly instantiated snapshot with identical coordinates/epoch (e.g. background
            // watcher refresh while a sync dialog is open) must still pass the semantic guard.
            Object refreshedSame = policySnapshot(
                    io.github.hakjuoh.protege_mcp.policy.ProjectPolicy.notFound(), false);
            setField(view, "policySnapshot", refreshedSame);
            assertTrue((Boolean) guard.invoke(view, snapshot),
                    "watcher refresh with identical policy coordinates must not drop pending edit");

            Method invalidate = ChatView.class.getDeclaredMethod("invalidatePolicySelection");
            invalidate.setAccessible(true);
            invalidate.invoke(view);
            assertFalse((Boolean) guard.invoke(view, snapshot));
            setField(view, "policySnapshot", snapshot);
            assertFalse((Boolean) guard.invoke(view, snapshot),
                    "epoch bump from invalidatePolicySelection must reject prior-epoch snapshot");
            setField(view, "policySelectionEpoch", new java.util.concurrent.atomic.AtomicLong(0L));
            setField(view, "disposed", true);
            assertFalse((Boolean) guard.invoke(view, snapshot));
        } finally {
            loader.shutdownNow();
        }
    }

    @Test
    void responsiveTopBarWrapsToTwoRowsWhenNarrow() throws Exception {
        onEdt(() -> {
            javax.swing.JPanel left = new javax.swing.JPanel();
            left.setPreferredSize(new java.awt.Dimension(300, 24));
            javax.swing.JPanel right = new javax.swing.JPanel();
            right.setPreferredSize(new java.awt.Dimension(200, 24));

            ResponsiveTopBar bar = new ResponsiveTopBar(left, right);
            assertFalse(bar.isWrapped(600), "wide container does not wrap");
            assertEquals(24, bar.getPreferredSize().height, "1 row height when wide");

            bar.setBounds(0, 0, 600, 24);
            bar.doLayout();
            assertEquals(0, left.getX());
            assertEquals(400, right.getX(), "right component aligned to right edge");

            assertTrue(bar.isWrapped(450), "narrow container wraps");
            bar.setBounds(0, 0, 450, 52);
            bar.doLayout();
            assertEquals(0, left.getX());
            assertEquals(0, left.getY());
            assertEquals(0, right.getX());
            assertEquals(28, right.getY(), "right component on second row below left");
            return null;
        });
    }

    @Test
    void openProjectFileRunsOffEdtAndHandlesDuplicateOntologyIri(@TempDir java.nio.file.Path dir)
            throws Exception {
        java.nio.file.Path first = dir.resolve("first.ttl");
        java.nio.file.Path duplicate = dir.resolve("duplicate.ttl");
        String ttl = "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                + "<https://example.org/shared> a owl:Ontology .\n";
        java.nio.file.Files.writeString(first, ttl);
        java.nio.file.Files.writeString(duplicate, ttl);

        org.semanticweb.owlapi.model.OWLOntologyManager manager =
                org.semanticweb.owlapi.apibinding.OWLManager.createConcurrentOWLOntologyManager();
        org.semanticweb.owlapi.model.OWLOntology existing =
                manager.loadOntologyFromOntologyDocument(first.toFile());
        org.semanticweb.owlapi.model.OWLOntology other =
                manager.createOntology(org.semanticweb.owlapi.model.IRI.create("https://example.org/other"));
        AtomicReference<org.semanticweb.owlapi.model.OWLOntology> active =
                new AtomicReference<>(other);

        org.protege.editor.owl.model.OWLModelManager mm =
                (org.protege.editor.owl.model.OWLModelManager) java.lang.reflect.Proxy.newProxyInstance(
                        ChatViewTest.class.getClassLoader(),
                        new Class<?>[] {org.protege.editor.owl.model.OWLModelManager.class},
                        (proxy, method, args) -> switch (method.getName()) {
                            case "getOWLOntologyManager" -> manager;
                            case "getOntologies" -> manager.getOntologies();
                            case "getActiveOntology" -> active.get();
                            case "setActiveOntology" -> {
                                active.set((org.semanticweb.owlapi.model.OWLOntology) args[0]);
                                yield null;
                            }
                            case "fireEvent" -> null;
                            default -> throw new UnsupportedOperationException(method.getName());
                        });

        ChatView view = bareInstance();
        java.util.concurrent.ExecutorService loader =
                java.util.concurrent.Executors.newSingleThreadExecutor();
        java.util.concurrent.CountDownLatch switched = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<String> errorRef = new AtomicReference<>();
        try {
            setField(view, "policyLoader", loader);
            setField(view, "policyRefreshGeneration", new java.util.concurrent.atomic.AtomicLong());
            setField(view, "policySelectionEpoch", new java.util.concurrent.atomic.AtomicLong());
            setField(view, "openingOntologyPaths",
                    java.util.concurrent.ConcurrentHashMap.newKeySet());
            setField(view, "testModelManager", mm);
            view.duplicateOntologySwitchPrompter = (reqPath, existingLoc) -> {
                switched.countDown();
                return true;
            };
            view.openOntologyErrorReporter = (reqPath, msg) -> errorRef.set(msg);

            onEdt(() -> {
                view.openProjectFile(new ProjectWorkspaceSnapshot.ProjectFile(
                        duplicate, java.nio.file.Path.of("duplicate.ttl"),
                        ProjectWorkspaceSnapshot.FileKind.ONTOLOGY, true, false, null, List.of()));
                return null;
            });
            assertTrue(switched.await(10, java.util.concurrent.TimeUnit.SECONDS),
                    "duplicate-IRI prompt must fire after off-EDT parse");
            // Wait briefly for EDT activation after prompter returns true
            long deadline = System.currentTimeMillis() + 5_000L;
            while (active.get() != existing && System.currentTimeMillis() < deadline) {
                Thread.sleep(20);
            }
            assertEquals(existing, active.get(),
                    "accepting switch must activate the already-open ontology");
            org.junit.jupiter.api.Assertions.assertNull(errorRef.get());
        } finally {
            loader.shutdownNow();
        }
    }

    private static ChatView bareInstance() throws Exception {
        Field field = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        field.setAccessible(true);
        Object unsafe = field.get(null);
        Method allocate = unsafe.getClass().getMethod("allocateInstance", Class.class);
        return (ChatView) allocate.invoke(unsafe, ChatView.class);
    }

    private static Object policySnapshot(
            io.github.hakjuoh.protege_mcp.policy.ProjectPolicy policy,
            boolean synchronizationRequired) throws Exception {
        return policySnapshot(policy, synchronizationRequired, List.of());
    }

    private static Object policySnapshot(
            io.github.hakjuoh.protege_mcp.policy.ProjectPolicy policy,
            boolean synchronizationRequired, List<String> omittedBindings) throws Exception {
        Class<?> snapshotType = java.util.Arrays.stream(ChatView.class.getDeclaredClasses())
                .filter(type -> type.getSimpleName().equals("PolicyBadgeSnapshot"))
                .findFirst().orElseThrow();
        var constructor = snapshotType.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        return constructor.newInstance(java.nio.file.Path.of("ontology.ttl"),
                java.nio.file.Path.of("ontology.ttl"),
                "https://example.org/test", policy, List.of(), synchronizationRequired,
                omittedBindings, List.of(), "Policy", "tooltip", 0L);
    }

    @Test
    void openProjectFileOpensPolicyInEditor(@TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path policyFile = dir.resolve(".protege-mcp/project.yaml");
        java.nio.file.Files.createDirectories(policyFile.getParent());
        java.nio.file.Files.writeString(policyFile, "plugin_version: '>=0.9.0'\n");

        ChatView view = bareInstance();
        AtomicReference<java.nio.file.Path> opened = new AtomicReference<>();
        setField(view, "policyEditorOpener",
                (java.util.function.Consumer<java.nio.file.Path>) opened::set);

        ProjectWorkspaceSnapshot.ProjectFile file = new ProjectWorkspaceSnapshot.ProjectFile(
                policyFile,
                dir.relativize(policyFile),
                ProjectWorkspaceSnapshot.FileKind.POLICY,
                false,
                false,
                null,
                List.of());
        onEdt(() -> {
            view.openProjectFile(file);
            return null;
        });
        assertEquals(policyFile, opened.get());
        assertTrue(ChatView.canOpenProjectFile(file));
    }

    @Test
    void secureProjectSavePathAcceptsSymlinkedRootAndUiFetchResolvesGoverningPolicy(
            @TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path realRoot = java.nio.file.Files.createDirectories(dir.resolve("real"));
        java.nio.file.Path symlinkRoot = java.nio.file.Files.createSymbolicLink(
                dir.resolve("link-root"), realRoot);
        java.nio.file.Path underReal = realRoot.toRealPath().resolve("sub/onto.owl");
        assertEquals(realRoot.toRealPath().resolve("sub/onto.owl"),
                ChatView.secureProjectSavePath(symlinkRoot, underReal));

        // When no policy is passed to fetchLocalForUi, unrestricted network imports must still be blocked.
        java.nio.file.Path localOnt = java.nio.file.Files.writeString(
                realRoot.resolve("local.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/local> a owl:Ontology ;\n"
                        + "  owl:imports <http://127.0.0.1:9/evil.ttl> .\n");
        var err = assertThrows(io.github.hakjuoh.protege_mcp.tools.ToolArgException.class,
                () -> io.github.hakjuoh.protege_mcp.tools.OntologyDocumentLoader.fetchLocalForUi(
                        localOnt, List.of(), null));
        assertTrue(err.getMessage().contains("http://127.0.0.1:9/evil.ttl"), err::getMessage);
    }

    @Test
    void sameDocumentSeesThroughSymlinkedPaths(@org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) throws Exception {
        java.nio.file.Path real = java.nio.file.Files.createDirectories(temp.resolve("real"));
        java.nio.file.Path file = java.nio.file.Files.writeString(real.resolve("core.owl"), "");
        java.nio.file.Path link = temp.resolve("link");
        try {
            java.nio.file.Files.createSymbolicLink(link, real);
        } catch (UnsupportedOperationException | java.io.IOException noSymlinks) {
            org.junit.jupiter.api.Assumptions.assumeTrue(false, "symlinks unavailable");
        }
        assertTrue(ChatView.sameDocument(file, file));
        assertTrue(ChatView.sameDocument(link.resolve("core.owl"), file.toRealPath()));
        assertFalse(ChatView.sameDocument(link.resolve("core.owl"), real.resolve("other.owl")));
        assertFalse(ChatView.sameDocument(null, file));
    }

    @Test
    void formatOpenOntologyErrorDeduplicatesPathPrefixAndHandlesBlankMessages() {
        java.nio.file.Path path = java.nio.file.Path.of(
                "/Users/example/ontologies/era.ttl");
        String raw = "Could not load ontology document '" + path
                + "': remote import 'http://www.opengis.net/ont/geosparql#' was required.\n"
                + "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<catalog/>";
        String formatted = ChatView.formatOpenOntologyError(path, raw);
        assertEquals(
                "Could not load ontology document:\n" + path + "\n\n"
                        + "remote import 'http://www.opengis.net/ont/geosparql#' was required.\n"
                        + "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<catalog/>",
                formatted);

        assertEquals(
                "Could not load ontology document:\n" + path + "\n\nParse failed at line 3",
                ChatView.formatOpenOntologyError(path, "Parse failed at line 3"));

        assertEquals(
                "Could not load ontology document:\n" + path + "\n\nUnknown error",
                ChatView.formatOpenOntologyError(path, "   "));
        assertEquals(
                "Could not load ontology document:\n" + path + "\n\nUnknown error",
                ChatView.formatOpenOntologyError(path, null));
    }

    @Test
    void openProjectFileCase1CatalogResolvesWithoutPrompting(@TempDir java.nio.file.Path dir)
            throws Exception {
        java.nio.file.Path importsDir = java.nio.file.Files.createDirectories(dir.resolve("imports"));
        java.nio.file.Files.writeString(importsDir.resolve("geo.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<http://www.opengis.net/ont/geosparql> a owl:Ontology .\n");
        java.nio.file.Files.writeString(dir.resolve("catalog-v001.xml"), """
                <?xml version="1.0" encoding="UTF-8"?>
                <catalog prefer="public" xmlns="urn:oasis:names:tc:entity:xmlns:xml:catalog">
                  <uri name="http://www.opengis.net/ont/geosparql#" uri="imports/geo.ttl"/>
                </catalog>
                """);
        java.nio.file.Path root = java.nio.file.Files.writeString(dir.resolve("era.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<http://data.europa.eu/949/> a owl:Ontology ;\n"
                        + "    owl:imports <http://www.opengis.net/ont/geosparql#> .\n");

        OpenHarness harness = new OpenHarness();
        try {
            harness.view.localImportCatalogPrompter = (p, m) -> {
                throw new AssertionError("local catalog prompt must not fire in Case 1");
            };
            harness.view.remoteImportAccessPrompter = p -> {
                throw new AssertionError("remote access prompt must not fire in Case 1");
            };

            openOntologyFile(harness.view, root);
            assertTrue(waitUntil(() -> "http://data.europa.eu/949/".equals(harness.activeIri())),
                    "ontology must open directly when catalog-v001.xml resolves imports");
            org.junit.jupiter.api.Assertions.assertNull(harness.errorRef.get());
        } finally {
            harness.close();
        }
    }

    @Test
    void openProjectFileCase2LocalMatchDeclineAndApprove(@TempDir java.nio.file.Path dir)
            throws Exception {
        java.nio.file.Path importsDir = java.nio.file.Files.createDirectories(dir.resolve("imports"));
        java.nio.file.Files.writeString(importsDir.resolve("geo.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<http://www.opengis.net/ont/geosparql> a owl:Ontology .\n");
        java.nio.file.Path root = java.nio.file.Files.writeString(dir.resolve("era.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<http://data.europa.eu/949/> a owl:Ontology ;\n"
                        + "    owl:imports <http://www.opengis.net/ont/geosparql#> .\n");

        OpenHarness harness = new OpenHarness();
        try {
            java.util.concurrent.CountDownLatch declinedLatch =
                    new java.util.concurrent.CountDownLatch(1);
            harness.view.localImportCatalogPrompter = (p, matches) -> {
                declinedLatch.countDown();
                return false;
            };
            harness.view.remoteImportAccessPrompter = p -> {
                throw new AssertionError("remote prompt must not fire when local match exists");
            };

            openOntologyFile(harness.view, root);
            assertTrue(declinedLatch.await(10, java.util.concurrent.TimeUnit.SECONDS));
            assertTrue(waitUntil(() -> harness.openingPaths.isEmpty()),
                    "openingOntologyPaths must be cleared after decline");
            assertFalse(java.nio.file.Files.exists(dir.resolve("catalog-v001.xml")),
                    "declining Case 2 must not write catalog-v001.xml");
            org.junit.jupiter.api.Assertions.assertNull(harness.errorRef.get());

            java.util.concurrent.CountDownLatch approvedLatch =
                    new java.util.concurrent.CountDownLatch(1);
            harness.view.localImportCatalogPrompter = (p, matches) -> {
                approvedLatch.countDown();
                return true;
            };
            openOntologyFile(harness.view, root);
            assertTrue(approvedLatch.await(10, java.util.concurrent.TimeUnit.SECONDS));
            assertTrue(waitUntil(() -> "http://data.europa.eu/949/".equals(harness.activeIri())),
                    "approving Case 2 must update catalog-v001.xml and open ontology");
            assertTrue(java.nio.file.Files.isRegularFile(dir.resolve("catalog-v001.xml")));
            org.junit.jupiter.api.Assertions.assertNull(harness.errorRef.get());
        } finally {
            harness.close();
        }
    }

    @Test
    void openProjectFileCase3RemoteDeclineDownloadFailureAndApprove(@TempDir java.nio.file.Path dir)
            throws Exception {
        java.nio.file.Path root = java.nio.file.Files.writeString(dir.resolve("era.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<http://data.europa.eu/949/> a owl:Ontology ;\n"
                        + "    owl:imports <http://www.opengis.net/ont/geosparql#> .\n");

        OpenHarness harness = new OpenHarness();
        try {
            // 1. Decline -> no files written, no error dialog
            java.util.concurrent.CountDownLatch declined =
                    new java.util.concurrent.CountDownLatch(1);
            harness.view.remoteImportAccessPrompter = prompt -> {
                assertEquals(List.of("www.opengis.net"), prompt.exactHosts());
                assertEquals(List.of("*.opengis.net"), prompt.wildcardHosts());
                assertTrue(prompt.hasDistinctWildcardOption());
                declined.countDown();
                return null;
            };
            openOntologyFile(harness.view, root);
            assertTrue(declined.await(10, java.util.concurrent.TimeUnit.SECONDS));
            assertTrue(waitUntil(() -> harness.openingPaths.isEmpty()));
            assertFalse(java.nio.file.Files.exists(dir.resolve(".protege-mcp/project.yaml")));
            assertFalse(java.nio.file.Files.exists(dir.resolve("catalog-v001.xml")));
            org.junit.jupiter.api.Assertions.assertNull(harness.errorRef.get());

            // 2. Approve exact host, download fails -> project.yaml kept, catalog not created, error shown
            harness.view.remoteImportAccessPrompter = ChatView.RemoteImportPrompt::exactHosts;
            harness.view.remoteImportDownloader = (docPath, policy, iris, timeout, listener, cancelled) -> {
                throw new java.io.IOException("HTTP 503 fetching geosparql");
            };
            openOntologyFile(harness.view, root);
            assertTrue(waitUntil(() -> harness.errorRef.get() != null));
            assertTrue(harness.errorRef.get().contains("HTTP 503"), harness.errorRef.get());
            assertTrue(java.nio.file.Files.isRegularFile(dir.resolve(".protege-mcp/project.yaml")),
                    "project.yaml must remain after download failure");
            assertFalse(java.nio.file.Files.exists(dir.resolve("catalog-v001.xml")));

            // 3. Approve exact host -> hits UnapprovedRedirectHostException -> prompt wildcard -> succeeds
            harness.errorRef.set(null);
            java.util.concurrent.atomic.AtomicInteger promptCount =
                    new java.util.concurrent.atomic.AtomicInteger();
            harness.view.remoteImportAccessPrompter = prompt -> {
                int step = promptCount.incrementAndGet();
                if (step == 1) {
                    return prompt.exactHosts();
                }
                assertEquals(List.of("defs.opengis.net"), prompt.exactHosts());
                assertEquals(List.of("*.opengis.net"), prompt.wildcardHosts());
                return prompt.wildcardHosts();
            };
            harness.view.remoteImportDownloader = (docPath, policy, iris, timeout, listener, cancelled) -> {
                @SuppressWarnings("unchecked")
                List<String> allowed = (List<String>)
                        ((java.util.Map<?, ?>) policy.effective().get("network")).get("allowed_hosts");
                if (!allowed.contains("*.opengis.net")) {
                    throw new io.github.hakjuoh.protege_mcp.tools.PinnedOntologyHttpFetcher
                            .UnapprovedRedirectHostException(
                            java.net.URI.create("http://www.opengis.net/ont/geosparql#"),
                            java.net.URI.create("https://defs.opengis.net/ont/geosparql.ttl"),
                            "defs.opengis.net",
                            "HTTP redirect to unapproved host 'defs.opengis.net' is not permitted");
                }
                java.nio.file.Path importsDir = java.nio.file.Files.createDirectories(
                        docPath.getParent().resolve("imports"));
                java.nio.file.Path geoFile = java.nio.file.Files.writeString(
                        importsDir.resolve("geosparql.ttl"),
                        "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                                + "<http://www.opengis.net/ont/geosparql> a owl:Ontology .\n");
                java.nio.file.Path cat = io.github.hakjuoh.protege_mcp.tools.UiOntologyImportResolver
                        .mergeCatalogEntries(docPath,
                                java.util.Map.of("http://www.opengis.net/ont/geosparql#", geoFile));
                return new io.github.hakjuoh.protege_mcp.tools.UiOntologyImportResolver
                        .BatchDownloadResult(cat, List.of(), List.of());
            };
            openOntologyFile(harness.view, root);
            assertTrue(waitUntil(() -> "http://data.europa.eu/949/".equals(harness.activeIri())),
                    "approving redirect wildcard in Case 3 must download and open ontology");
            assertEquals(2, promptCount.get());
            assertTrue(java.nio.file.Files.isRegularFile(dir.resolve("catalog-v001.xml")));
            org.junit.jupiter.api.Assertions.assertNull(harness.errorRef.get());
        } finally {
            harness.close();
        }
    }

    @Test
    void openProjectFileCase3PartialDownloadFailurePromptsOpenWithoutFailedImports(
            @TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path root = java.nio.file.Files.writeString(dir.resolve("music.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<http://purl.org/ontology/mo/> a owl:Ontology ;\n"
                        + "    owl:imports <http://www.w3.org/2006/time> ,\n"
                        + "                <http://purl.org/NET/c4dm/keys.owl> .\n");

        OpenHarness harness = new OpenHarness();
        try {
            harness.view.remoteImportAccessPrompter = ChatView.RemoteImportPrompt::exactHosts;
            harness.view.remoteImportDownloader = (docPath, policy, iris, timeout, listener, cancelled) -> {
                java.nio.file.Path importsDir = java.nio.file.Files.createDirectories(
                        docPath.getParent().resolve("imports"));
                java.nio.file.Path timeFile = java.nio.file.Files.writeString(
                        importsDir.resolve("time.ttl"),
                        "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                                + "<http://www.w3.org/2006/time> a owl:Ontology .\n");
                java.nio.file.Path cat = io.github.hakjuoh.protege_mcp.tools.UiOntologyImportResolver
                        .mergeCatalogEntries(docPath,
                                java.util.Map.of("http://www.w3.org/2006/time", timeFile));
                return new io.github.hakjuoh.protege_mcp.tools.UiOntologyImportResolver
                        .BatchDownloadResult(
                        cat,
                        List.of(new io.github.hakjuoh.protege_mcp.tools.UiOntologyImportResolver
                                .DownloadedImport("http://www.w3.org/2006/time", timeFile,
                                "http://www.w3.org/2006/time", null)),
                        List.of(new io.github.hakjuoh.protege_mcp.tools.UiOntologyImportResolver
                                .FailedImport("http://purl.org/NET/c4dm/keys.owl", "HTTP 404")));
            };

            // 1. Decline opening without failed imports -> aborts cleanly without error dialog
            java.util.concurrent.CountDownLatch declined =
                    new java.util.concurrent.CountDownLatch(1);
            harness.view.openWithoutFailedImportsPrompter = (p, failures) -> {
                assertEquals(1, failures.size());
                declined.countDown();
                return false;
            };
            openOntologyFile(harness.view, root);
            assertTrue(declined.await(10, java.util.concurrent.TimeUnit.SECONDS));
            assertTrue(waitUntil(() -> harness.openingPaths.isEmpty()));
            assertEquals("https://example.org/bootstrap", harness.activeIri());
            org.junit.jupiter.api.Assertions.assertNull(harness.errorRef.get());

            // 2. Approve opening without failed imports -> attaches ontology cleanly
            harness.view.openWithoutFailedImportsPrompter = (p, failures) -> true;
            openOntologyFile(harness.view, root);
            assertTrue(waitUntil(() -> "http://purl.org/ontology/mo/".equals(harness.activeIri())),
                    "approving Open Without Failed Import(s) must attach the ontology");
            org.junit.jupiter.api.Assertions.assertNull(harness.errorRef.get());
        } finally {
            harness.close();
        }
    }

    @Test
    void openProjectFileReportsProgressHidesForPromptAndSupportsCancel(@TempDir java.nio.file.Path dir)
            throws Exception {
        java.nio.file.Path root = java.nio.file.Files.writeString(dir.resolve("music.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<http://purl.org/ontology/mo/> a owl:Ontology ;\n"
                        + "    owl:imports <http://www.w3.org/2006/time> .\n");

        OpenHarness harness = new OpenHarness();
        try {
            List<String> events = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
            java.util.concurrent.atomic.AtomicBoolean cancelledFlag =
                    new java.util.concurrent.atomic.AtomicBoolean();
            java.util.concurrent.CountDownLatch closedLatch =
                    new java.util.concurrent.CountDownLatch(1);
            harness.view.openProgressFactory = p -> new OpenProgressHandle() {
                @Override
                public void update(String status, int completed, int total) {
                    events.add("update:" + completed + "/" + total + ":" + status);
                }

                @Override
                public void hideForPrompt() {
                    events.add("hideForPrompt");
                }

                @Override
                public boolean isCancelled() {
                    return cancelledFlag.get();
                }

                @Override
                public void close() {
                    events.add("close");
                    closedLatch.countDown();
                }
            };

            harness.view.remoteImportAccessPrompter = ChatView.RemoteImportPrompt::exactHosts;
            harness.view.remoteImportDownloader = (docPath, policy, iris, timeout, listener, cancel) -> {
                if (listener != null) {
                    listener.onProgress(0, 1, "Downloading import 1 of 1:\n" + iris.get(0));
                }
                cancelledFlag.set(true);
                throw new java.util.concurrent.CancellationException("cancelled by user");
            };

            openOntologyFile(harness.view, root);
            assertTrue(closedLatch.await(10, java.util.concurrent.TimeUnit.SECONDS));
            assertTrue(waitUntil(() -> harness.openingPaths.isEmpty()));
            assertTrue(events.contains("hideForPrompt"));
            assertTrue(events.stream().anyMatch(e -> e.startsWith("update:0/1:Downloading import")));
            assertTrue(events.contains("close"));
            org.junit.jupiter.api.Assertions.assertNull(harness.errorRef.get(),
                    "user cancellation must not trigger an error dialog");
        } finally {
            harness.close();
        }
    }

    @Test
    void openProjectFileBlocksLoopbackImportWithoutPrompting(@TempDir java.nio.file.Path dir)
            throws Exception {
        java.nio.file.Path root = java.nio.file.Files.writeString(dir.resolve("evil.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/evil> a owl:Ontology ;\n"
                        + "    owl:imports <http://127.0.0.1:9/evil.ttl> .\n");

        OpenHarness harness = new OpenHarness();
        try {
            harness.view.localImportCatalogPrompter = (p, m) -> {
                throw new AssertionError("local prompt must not fire for loopback");
            };
            harness.view.remoteImportAccessPrompter = p -> {
                throw new AssertionError("remote prompt must not fire for loopback");
            };
            openOntologyFile(harness.view, root);
            assertTrue(waitUntil(() -> harness.errorRef.get() != null));
            assertTrue(harness.errorRef.get().contains("127.0.0.1:9/evil.ttl"),
                    harness.errorRef.get());
        } finally {
            harness.close();
        }
    }

    private static void openOntologyFile(ChatView view, java.nio.file.Path file) throws Exception {
        onEdt(() -> {
            view.openProjectFile(new ProjectWorkspaceSnapshot.ProjectFile(
                    file, file.getFileName(),
                    ProjectWorkspaceSnapshot.FileKind.ONTOLOGY, true, false, null, List.of()));
            return null;
        });
    }

    private static boolean waitUntil(java.util.function.BooleanSupplier condition)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000L;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        return condition.getAsBoolean();
    }

    private static final class OpenHarness {
        final org.semanticweb.owlapi.model.OWLOntologyManager manager =
                org.semanticweb.owlapi.apibinding.OWLManager.createConcurrentOWLOntologyManager();
        final AtomicReference<org.semanticweb.owlapi.model.OWLOntology> active;
        final ChatView view;
        final java.util.concurrent.ExecutorService loader =
                java.util.concurrent.Executors.newSingleThreadExecutor();
        final java.util.Set<java.nio.file.Path> openingPaths =
                java.util.concurrent.ConcurrentHashMap.newKeySet();
        final AtomicReference<String> errorRef = new AtomicReference<>();

        OpenHarness() throws Exception {
            org.semanticweb.owlapi.model.OWLOntology bootstrap = manager.createOntology(
                    org.semanticweb.owlapi.model.IRI.create("https://example.org/bootstrap"));
            this.active = new AtomicReference<>(bootstrap);
            org.protege.editor.owl.model.OWLModelManager mm =
                    (org.protege.editor.owl.model.OWLModelManager) java.lang.reflect.Proxy.newProxyInstance(
                            ChatViewTest.class.getClassLoader(),
                            new Class<?>[] {org.protege.editor.owl.model.OWLModelManager.class},
                            (proxy, method, args) -> switch (method.getName()) {
                                case "getOWLOntologyManager" -> manager;
                                case "getOntologies" -> manager.getOntologies();
                                case "getActiveOntology" -> active.get();
                                case "setActiveOntology" -> {
                                    active.set((org.semanticweb.owlapi.model.OWLOntology) args[0]);
                                    yield null;
                                }
                                case "fireEvent" -> null;
                                default -> throw new UnsupportedOperationException(method.getName());
                            });
            this.view = bareInstance();
            setField(view, "policyLoader", loader);
            setField(view, "policyRefreshGeneration", new java.util.concurrent.atomic.AtomicLong());
            setField(view, "policySelectionEpoch", new java.util.concurrent.atomic.AtomicLong());
            setField(view, "openingOntologyPaths", openingPaths);
            setField(view, "testModelManager", mm);
            view.openOntologyErrorReporter = (reqPath, msg) -> errorRef.set(msg);
        }

        String activeIri() {
            var opt = active.get().getOntologyID().getOntologyIRI();
            return opt.isPresent() ? opt.get().toString() : null;
        }

        void close() {
            loader.shutdownNow();
        }
    }

    @Test
    void shouldRestoreComposerFocusOnlyWhenFocusIsAbsentOrInsideChatView() {
        javax.swing.JPanel chatPanel = new javax.swing.JPanel();
        javax.swing.JTextField inside = new javax.swing.JTextField();
        chatPanel.add(inside);
        javax.swing.JTextField outside = new javax.swing.JTextField();

        org.junit.jupiter.api.Assertions.assertTrue(
                ChatView.shouldRestoreComposerFocus(null, chatPanel));
        org.junit.jupiter.api.Assertions.assertTrue(
                ChatView.shouldRestoreComposerFocus(inside, chatPanel));
        org.junit.jupiter.api.Assertions.assertTrue(
                ChatView.shouldRestoreComposerFocus(chatPanel, chatPanel));
        org.junit.jupiter.api.Assertions.assertFalse(
                ChatView.shouldRestoreComposerFocus(outside, chatPanel),
                "must not steal focus when user is typing in another Protégé view");
    }

    private static void setField(ChatView view, String name, Object value) throws Exception {
        Field field = ChatView.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(view, value);
    }

    private static <T> T onEdt(Callable<T> action) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        javax.swing.SwingUtilities.invokeAndWait(
                () -> {
                    try {
                        result.set(action.call());
                    } catch (Throwable thrown) {
                        failure.set(thrown);
                    }
                });
        if (failure.get() instanceof Exception exception) {
            throw exception;
        }
        if (failure.get() instanceof Error error) {
            throw error;
        }
        return result.get();
    }
}
