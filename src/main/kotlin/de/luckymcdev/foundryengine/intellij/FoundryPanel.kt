package de.luckymcdev.foundryengine.intellij

import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.ide.actions.RevealFileAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.externalSystem.importing.ImportSpecBuilder
import com.intellij.openapi.externalSystem.model.execution.ExternalSystemTaskExecutionSettings
import com.intellij.openapi.externalSystem.service.execution.ProgressExecutionMode
import com.intellij.openapi.externalSystem.task.TaskCallback
import com.intellij.openapi.externalSystem.util.ExternalSystemUtil
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.CheckBoxList
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import org.jetbrains.annotations.PropertyKey
import org.jetbrains.plugins.gradle.util.GradleConstants
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.GridLayout
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.event.DocumentEvent

private const val BUNDLE = "messages.FoundryBundle"

/** Content of the FoundryEngine tool window. */
internal class FoundryPanel(private val project: Project) : JBPanel<FoundryPanel>(BorderLayout()) {

    private val projectDir: Path = Path.of(requireNotNull(project.basePath))

    private val bundleLabel = JBLabel()
    private val status = JBLabel()
    private val instances = ComboBox<InstanceDetector.Candidate>()
    private val modsPath = TextFieldWithBrowseButton()
    private val foundryDir = TextFieldWithBrowseButton()
    private val prismExe = TextFieldWithBrowseButton()

    private val jarList = CheckBoxList<String>()
    private val jarNames = mutableListOf<String>()

    private val libraryList = CheckBoxList<String>()
    private val libraryNames = mutableListOf<String>()

    private val runButton = JButton()

    private var detected: List<InstanceDetector.Candidate> = emptyList()
    private var adjusting = false
    private var pendingSelection: List<String>? = null
    private var pendingLibrarySelection: List<String>? = null

    init {
        modsPath.addBrowseFolderListener(
            project,
            FileChooserDescriptorFactory.createSingleFolderDescriptor()
                .withTitle(FoundryBundle.message("chooser.mods")),
        )
        foundryDir.addBrowseFolderListener(
            project,
            FileChooserDescriptorFactory.createSingleFolderDescriptor()
                .withTitle(FoundryBundle.message("chooser.foundry")),
        )
        prismExe.addBrowseFolderListener(
            project,
            FileChooserDescriptorFactory.createSingleFileNoJarsDescriptor()
                .withTitle(FoundryBundle.message("chooser.prism")),
        )

        (foundryDir.textField as? JBTextField)?.emptyText?.text = FoundryBundle.message("field.foundry.hint")
        (prismExe.textField as? JBTextField)?.emptyText?.text = FoundryBundle.message("field.prism.hint")

        modsPath.textField.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                if (!adjusting) {
                    rescanJars()
                    selectMatchingInstance()
                }
            }
        })
        prismExe.textField.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) = updateRunButton()
        })

        foundryDir.textField.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                if (!adjusting) {
                    rescanLibraries()
                }
            }
        })

        instances.addActionListener {
            val candidate = instances.selectedItem as? InstanceDetector.Candidate
            if (!adjusting && candidate != null) {
                modsPath.text = candidate.modsDir.toString()
            }
        }
        runButton.addActionListener { runClient() }

        val jarScroll = JBScrollPane(jarList).also { it.preferredSize = Dimension(0, JBUI.scale(160)) }
        val libraryScroll = JBScrollPane(libraryList).also { it.preferredSize = Dimension(0, JBUI.scale(120)) }

        val instanceRow = row(instances, button("button.detect") { detect() })
        val foundryRow = row(foundryDir, button("button.use.instance") { useInstanceFoundryDir() })
        val libraryRow = row(libraryScroll, button("button.reload.libs") { rescanLibraries() })

        val buttons = JPanel(GridLayout(0, 2, JBUI.scale(4), JBUI.scale(4)))
        buttons.add(button("button.apply") { applyAndSync() })
        buttons.add(button("button.reset") { reset() })
        buttons.add(button("button.build") { runGradle("buildBundle") })
        buttons.add(button("button.deploy") { runGradle("deployBundle") })
        buttons.add(runButton)
        buttons.add(button("button.open") { openBundlesFolder() })
        buttons.add(button("button.open.cache") { openLibraryCache() })

        val form = FormBuilder.createFormBuilder()
            .addComponent(bundleLabel)
            .addSeparator(8)
            .addLabeledComponent(FoundryBundle.message("label.instances"), instanceRow, true)
            .addLabeledComponent(FoundryBundle.message("label.mods"), modsPath, true)
            .addLabeledComponent(FoundryBundle.message("label.jars"), jarScroll, true)
            .addComponent(status)
            .addSeparator(8)
            .addLabeledComponent(FoundryBundle.message("label.foundry"), foundryRow, true)
            .addLabeledComponent(FoundryBundle.message("label.libraries"), libraryRow, true)
            .addLabeledComponent(FoundryBundle.message("label.prism"), prismExe, true)
            .addSeparator(8)
            .addComponent(buttons)
            .addComponentFillVertically(JPanel(), 0)
            .panel
        form.border = JBUI.Borders.empty(8)
        add(JBScrollPane(form), BorderLayout.CENTER)

        load()
    }

    private fun button(@PropertyKey(resourceBundle = BUNDLE) key: String, action: () -> Unit): JButton =
        JButton(FoundryBundle.message(key)).also { b -> b.addActionListener { action() } }

    private fun row(center: JComponent, east: JComponent): JPanel =
        JPanel(BorderLayout(JBUI.scale(4), 0)).also {
            it.add(center, BorderLayout.CENTER)
            it.add(east, BorderLayout.EAST)
        }

    private fun load() {
        val info = BundleInfo.read(projectDir)
        bundleLabel.text = if (info == null) {
            FoundryBundle.message("bundle.none")
        } else {
            FoundryBundle.message("bundle.label", info.displayName, info.folderName)
        }

        val cfg = FoundryConfig.load(projectDir)
        adjusting = true
        modsPath.text = cfg.modsPath
        foundryDir.text = cfg.foundryDir
        prismExe.text = cfg.prismExe
        adjusting = false

        pendingSelection = cfg.modJars.ifEmpty { null }
        pendingLibrarySelection = cfg.libraryJars.ifEmpty { null }

        rescanJars()
        rescanLibraries()
        updateRunButton()
        detect()
    }

    private fun getFoundryDirPath(): Path {
        val text = foundryDir.text.trim()
        return if (text.isEmpty()) {
            projectDir.resolve("run/FoundryEngine")
        } else {
            projectDir.resolve(text).normalize()
        }
    }

    private fun getBundlesDirPath(): Path = getFoundryDirPath().resolve("bundles")

    private fun getLibraryCachePath(): Path = getFoundryDirPath().resolve(".cache").resolve("libraries")

    private fun openBundlesFolder() {
        val dir = getBundlesDirPath()
        if (Files.isDirectory(dir)) {
            RevealFileAction.openDirectory(dir)
        } else {
            showNotification(FoundryBundle.message("notify.folder.missing", dir), NotificationType.WARNING)
        }
    }

    private fun openLibraryCache() {
        val dir = getLibraryCachePath()
        if (Files.isDirectory(dir)) {
            RevealFileAction.openDirectory(dir)
        } else {
            showNotification(FoundryBundle.message("notify.cache.missing", dir), NotificationType.WARNING)
        }
    }

    private fun modsDirOrNull(): Path? {
        val text = modsPath.text.trim()
        if (text.isEmpty()) return null
        return try {
            Path.of(text).takeIf { Files.isDirectory(it) }
        } catch (e: RuntimeException) {
            null
        }
    }

    private fun currentSelection(): List<String> =
        jarNames.filterIndexed { index, _ -> jarList.isItemSelected(index) }

    private fun currentLibrarySelection(): List<String> =
        libraryNames.filterIndexed { index, _ -> libraryList.isItemSelected(index) }

    private fun selectedPrismId(): String? =
        (instances.selectedItem as? InstanceDetector.Candidate)?.prismId

    private fun updateRunButton() {
        runButton.text = if (selectedPrismId() != null) {
            FoundryBundle.message("button.launch.prism")
        } else {
            FoundryBundle.message("button.run")
        }
    }

    private fun selectMatchingInstance() {
        val current = modsDirOrNull()?.normalize()
        val match = detected.firstOrNull { current != null && it.modsDir.normalize() == current }
        adjusting = true
        try {
            instances.selectedItem = match
        } finally {
            adjusting = false
        }
        updateRunButton()
    }

    private fun rescanJars() {
        val keep = pendingSelection ?: currentSelection()
        pendingSelection = null

        jarNames.clear()
        jarList.clear()

        val dir = modsDirOrNull()
        if (dir != null) {
            try {
                val names = Files.list(dir).use { files -> files.map { it.fileName.toString() }.toList() }
                jarNames += names
                    .filter { it.endsWith(".jar", ignoreCase = true) }
                    .sortedWith(String.CASE_INSENSITIVE_ORDER)
            } catch (e: IOException) {
                // unreadable folder
            }
        }

        var selected = jarNames.filter { it in keep }.toSet()
        if (selected.isEmpty()) {
            selected = jarNames.filter { InstanceDetector.isEngineJar(it) }.toSet()
        }
        jarNames.forEach { jarList.addItem(it, it, it in selected) }

        val engine = jarNames.firstOrNull { InstanceDetector.isEngineJar(it) }
        status.text = when {
            dir == null && modsPath.text.isBlank() -> FoundryBundle.message("status.none")
            dir == null -> FoundryBundle.message("status.notfound")
            engine != null -> FoundryBundle.message("status.jars", jarNames.size, engine)
            else -> FoundryBundle.message("status.jars.noengine", jarNames.size)
        }
    }

    private fun rescanLibraries() {
        val keep = pendingLibrarySelection ?: currentLibrarySelection()
        pendingLibrarySelection = null

        libraryNames.clear()
        libraryList.clear()

        val cacheDir = getLibraryCachePath()
        if (Files.isDirectory(cacheDir)) {
            try {
                val names = Files.walk(cacheDir).use { stream ->
                    stream.filter { Files.isRegularFile(it) && it.toString().endsWith(".jar", ignoreCase = true) }
                        .map { cacheDir.relativize(it).toString().replace('\\', '/') }
                        .toList()
                }
                libraryNames += names.sortedWith(String.CASE_INSENSITIVE_ORDER)
            } catch (e: IOException) {
                // unreadable folder
            }
        }

        var selected = libraryNames.filter { it in keep }.toSet()
        if (keep.isEmpty()) {
            selected = libraryNames.toSet()
        }
        libraryNames.forEach { libraryList.addItem(it, it, it in selected) }
    }

    private fun detect() {
        ApplicationManager.getApplication().executeOnPooledThread(Runnable {
            val found = InstanceDetector.detect(projectDir)
            ApplicationManager.getApplication().invokeLater({
                detected = found
                adjusting = true
                try {
                    instances.removeAllItems()
                    found.forEach { instances.addItem(it) }
                } finally {
                    adjusting = false
                }
                selectMatchingInstance()
            }, ModalityState.any())
        })
    }

    private fun save(): Boolean {
        val cfg = FoundryConfig(
            modsPath = modsPath.text.trim(),
            foundryDir = foundryDir.text.trim(),
            modJars = currentSelection(),
            libraryJars = currentLibrarySelection(),
            prismExe = prismExe.text.trim(),
        )
        return try {
            cfg.save(projectDir)
            true
        } catch (e: IOException) {
            showNotification(
                FoundryBundle.message("notify.write.failed", FoundryConfig.file(projectDir), e.message ?: ""),
                NotificationType.ERROR,
            )
            false
        }
    }

    private fun syncGradle() {
        ExternalSystemUtil.refreshProject(
            projectDir.toString(),
            ImportSpecBuilder(project, GradleConstants.SYSTEM_ID).build(),
        )
    }

    private fun applyAndSync() {
        if (save()) syncGradle()
    }

    private fun reset() {
        try {
            FoundryConfig.delete(projectDir)
        } catch (e: IOException) {
            showNotification(FoundryBundle.message("notify.delete.failed", e.message ?: ""), NotificationType.ERROR)
            return
        }
        adjusting = true
        modsPath.text = ""
        foundryDir.text = ""
        prismExe.text = ""
        adjusting = false
        pendingSelection = null
        pendingLibrarySelection = null
        rescanJars()
        rescanLibraries()
        selectMatchingInstance()
        detect()
        syncGradle()
    }

    private fun useInstanceFoundryDir() {
        val parent = modsDirOrNull()?.parent ?: return
        foundryDir.text = parent.resolve("FoundryEngine").toString()
    }

    private fun runGradle(task: String, afterSuccess: (() -> Unit)? = null) {
        if (!save()) return
        val settings = ExternalSystemTaskExecutionSettings().apply {
            externalProjectPath = projectDir.toString()
            taskNames = listOf(task)
            externalSystemIdString = GradleConstants.SYSTEM_ID.id
        }
        if (afterSuccess == null) {
            ExternalSystemUtil.runTask(settings, DefaultRunExecutor.EXECUTOR_ID, project, GradleConstants.SYSTEM_ID)
        } else {
            val callback = object : TaskCallback {
                override fun onSuccess() = afterSuccess()
                override fun onFailure() {}
            }
            ExternalSystemUtil.runTask(
                settings,
                DefaultRunExecutor.EXECUTOR_ID,
                project,
                GradleConstants.SYSTEM_ID,
                callback,
                ProgressExecutionMode.IN_BACKGROUND_ASYNC,
            )
        }
    }

    private fun runClient() {
        val instanceId = selectedPrismId()
        if (instanceId == null) {
            runGradle("runClient")
            return
        }

        val exe = PrismLauncher.findExecutable(prismExe.text)
        if (exe == null) {
            showNotification(FoundryBundle.message("notify.prism.missing"), NotificationType.WARNING)
            return
        }

        if (foundryDir.text.isBlank()) useInstanceFoundryDir()

        runGradle("deployBundle") {
            PrismLauncher.launch(exe, instanceId) { error ->
                if (error == null) {
                    showNotification(
                        FoundryBundle.message("notify.prism.launched", instanceId),
                        NotificationType.INFORMATION
                    )
                } else {
                    showNotification(FoundryBundle.message("notify.prism.failed", error), NotificationType.ERROR)
                }
            }
        }
    }

    private fun showNotification(message: String, type: NotificationType) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup("FoundryEngine")
            .createNotification(message, type)
            .notify(project)
    }
}