package com.jarvis.assistant.character

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.data.preferences.AppPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Automatic Asset Discovery, Validation & Persistence Manager for MYRA Live Characters.
 * Discovers templates from:
 * 1) `assets/characters/<folder>/` (unlimited folders added by developer/user)
 * 2) `filesDir/custom_characters/<folder>/` (runtime imported characters)
 */
object CharacterRepository {

    private const val ASSETS_CHAR_ROOT = "characters"
    private const val LOCAL_CHAR_DIR = "custom_characters"
    private const val DEFAULT_CHARACTER_ID = "myra_default"

    private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp")
    private val VIDEO_EXTENSIONS = setOf("mp4", "webm", "mov")

    private val _templates = MutableStateFlow<List<CharacterTemplate>>(emptyList())
    val templates: StateFlow<List<CharacterTemplate>> = _templates.asStateFlow()

    private val _activeTemplate = MutableStateFlow<CharacterTemplate?>(null)
    val activeTemplate: StateFlow<CharacterTemplate?> = _activeTemplate.asStateFlow()

    fun refreshCatalog(
        context: Context,
        prefs: AppPreferences = JarvisApp.instance.preferences
    ): List<CharacterTemplate> {
        val discovered = mutableListOf<CharacterTemplate>()

        // 1. Auto-discover from APK assets/characters/*
        val assetFolders = runCatching { context.assets.list(ASSETS_CHAR_ROOT)?.toList() ?: emptyList() }
            .getOrDefault(emptyList())
            .sortedWith(compareBy<String> { it != DEFAULT_CHARACTER_ID }.thenBy { it })

        for (folder in assetFolders) {
            val folderPath = "$ASSETS_CHAR_ROOT/$folder"
            val entries = runCatching { context.assets.list(folderPath)?.toList() ?: emptyList() }
                .getOrDefault(emptyList())
            if (entries.isEmpty()) continue

            val jsonText = if ("character.json" in entries) {
                runCatching {
                    context.assets.open("$folderPath/character.json").bufferedReader().use { it.readText() }
                }.getOrNull()
            } else null

            val template = parseFolderTemplate(
                folderName = folder,
                basePath = folderPath,
                sourceType = CharacterSourceType.ASSET,
                entries = entries,
                manifestJson = jsonText,
                savedOverrideJson = prefs.getCharacterCustomizationJson(folder)
            )
            if (template != null) discovered.add(template)
        }

        // 2. Auto-discover runtime-imported folders in filesDir/custom_characters/*
        val localRoot = File(context.filesDir, LOCAL_CHAR_DIR)
        val localFolders = localRoot.listFiles { f -> f.isDirectory }
            ?.sortedBy { it.name }
            ?: emptyList()

        for (dir in localFolders) {
            val entries = dir.listFiles()?.map { it.name } ?: emptyList()
            if (entries.isEmpty()) continue
            val manifestFile = File(dir, "character.json")
            val jsonText = if (manifestFile.exists()) runCatching { manifestFile.readText() }.getOrNull() else null
            val template = parseFolderTemplate(
                folderName = dir.name,
                basePath = dir.absolutePath,
                sourceType = CharacterSourceType.LOCAL_IMPORT,
                entries = entries,
                manifestJson = jsonText,
                savedOverrideJson = prefs.getCharacterCustomizationJson(dir.name)
            )
            if (template != null) discovered.add(template)
        }

        _templates.value = discovered
        val selectedId = prefs.selectedLiveCharacterId
        val active = discovered.firstOrNull { it.id == selectedId }
            ?: discovered.firstOrNull { it.id == DEFAULT_CHARACTER_ID }
            ?: discovered.firstOrNull()

        if (active != null) {
            _activeTemplate.value = active
            CharacterStateEngine.applyActiveTemplate(active)
        }
        return discovered
    }

    fun getSelectedTemplate(
        context: Context,
        prefs: AppPreferences = JarvisApp.instance.preferences
    ): CharacterTemplate? {
        val current = _activeTemplate.value
        if (current != null && current.id == prefs.selectedLiveCharacterId) return current
        refreshCatalog(context, prefs)
        return _activeTemplate.value
    }

    fun selectCharacter(
        context: Context,
        characterId: String,
        prefs: AppPreferences = JarvisApp.instance.preferences
    ): CharacterTemplate? {
        if (_templates.value.isEmpty()) refreshCatalog(context, prefs)
        val found = _templates.value.firstOrNull { it.id == characterId } ?: return null
        prefs.selectedLiveCharacterId = found.id
        _activeTemplate.value = found
        CharacterStateEngine.applyActiveTemplate(found)
        return found
    }

    fun saveCustomization(
        context: Context,
        characterId: String,
        customization: CharacterCustomization,
        prefs: AppPreferences = JarvisApp.instance.preferences
    ): CharacterTemplate? {
        prefs.setCharacterCustomizationJson(characterId, serializeCustomization(customization))
        refreshCatalog(context, prefs)
        return _templates.value.firstOrNull { it.id == characterId }
    }

    fun resetCustomization(
        context: Context,
        characterId: String,
        prefs: AppPreferences = JarvisApp.instance.preferences
    ): CharacterTemplate? {
        prefs.removeCharacterCustomization(characterId)
        refreshCatalog(context, prefs)
        return _templates.value.firstOrNull { it.id == characterId }
    }

    fun importCustomCharacterFromImageUri(
        context: Context,
        uri: Uri,
        desiredName: String? = null,
        prefs: AppPreferences = JarvisApp.instance.preferences
    ): CharacterTemplate? {
        return try {
            val fileName = resolveDisplayName(context, uri) ?: "character.png"
            val ext = fileName.substringAfterLast('.', "png").lowercase(Locale.ROOT)
                .let { if (it in IMAGE_EXTENSIONS) it else "png" }
            val folderName = "custom_${System.currentTimeMillis()}"
            val dir = File(File(context.filesDir, LOCAL_CHAR_DIR), folderName).apply { mkdirs() }
            val targetImg = File(dir, "preview.$ext")

            context.contentResolver.openInputStream(uri)?.use { input ->
                targetImg.outputStream().use { output -> input.copyTo(output) }
            } ?: return null

            val friendlyName = desiredName?.trim().takeIf { !it.isNullOrBlank() }
                ?: fileName.substringBeforeLast('.').replace('_', ' ').replace('-', ' ')
                    .ifBlank { "Custom Companion" }

            // Automatically detect face, eyes, and mouth landmarks for THIS uploaded character
            val analysisBmp = CharacterBitmapLoader.decodeFileForAnalysis(targetImg, maxDimensionPx = 720)
            val detection = if (analysisBmp != null) {
                try {
                    UniversalFaceLandmarkDetector.detectOrCached(analysisBmp, folderName)
                } finally {
                    if (!analysisBmp.isRecycled) analysisBmp.recycle()
                }
            } else null

            val detectedRig = detection?.rig ?: CharacterRigConfig()
            val detectedImgKey = detection?.imageSignature ?: ""

            val manifest = JSONObject().apply {
                put("id", folderName)
                put("name", friendlyName)
                put("subtitle", "Imported Live Companion • Rigged 2D")
                put("format", "mesh_rigged_2d")
                put("preview", targetImg.name)
                put("sprite", targetImg.name)
                put("auraColor", "#6366F1")
                put("rig", serializeRigJson(detectedRig))
                put("capabilities", JSONObject().apply {
                    put("lipSync", true)
                    put("idleAnimation", true)
                    put("speakingAnimation", true)
                    put("listeningAnimation", true)
                    put("thinkingAnimation", true)
                    put("expressions", JSONArray().apply {
                        CharacterExpression.values().forEach { put(it.name) }
                    })
                    put("scaleEdit", true)
                    put("positionEdit", true)
                    put("speedEdit", true)
                    put("transitionEdit", true)
                })
            }
            File(dir, "character.json").writeText(manifest.toString(2))
            if (detection != null) {
                val initialCust = CharacterCustomization(
                    calibratedRig = detectedRig,
                    calibratedImageKey = detectedImgKey,
                    calibrationSource = "auto"
                )
                prefs.setCharacterCustomizationJson(folderName, serializeCustomization(initialCust))
            }
            refreshCatalog(context, prefs)
            _templates.value.firstOrNull { it.id == folderName }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Pure parser/validator converting a character folder's entries + optional character.json
     * into a validated [CharacterTemplate]. Safe to test cleanly in JVM unit tests.
     */
    fun parseFolderTemplate(
        folderName: String,
        basePath: String,
        sourceType: CharacterSourceType,
        entries: List<String>,
        manifestJson: String?,
        savedOverrideJson: String? = null
    ): CharacterTemplate? {
        val warnings = mutableListOf<String>()
        val root = if (!manifestJson.isNullOrBlank()) {
            try {
                JSONObject(manifestJson)
            } catch (e: Exception) {
                warnings.add("Invalid character.json syntax: ${e.message}")
                null
            }
        } else null

        val previewCandidate = root?.optString("preview", "")?.takeIf { it.isNotBlank() && it in entries }
            ?: entries.firstOrNull { it.startsWith("preview.", true) }
            ?: entries.firstOrNull { it.substringAfterLast('.', "").lowercase(Locale.ROOT) in IMAGE_EXTENSIONS }
            ?: entries.firstOrNull { it.startsWith("idle.", true) }

        val spriteCandidate = root?.optString("sprite", "")?.takeIf { it.isNotBlank() && it in entries }
            ?: entries.firstOrNull { it.startsWith("sprite.", true) }
            ?: previewCandidate

        val idleCandidate = root?.optString("idle", "")?.takeIf { it.isNotBlank() && it in entries }
            ?: entries.firstOrNull { it.startsWith("idle.", true) }
            ?: ""

        if (previewCandidate == null && spriteCandidate == null && idleCandidate.isBlank()) {
            return null // Empty / incompatible folder with no renderable visual asset
        }

        val formatStr = root?.optString("format", "")?.lowercase(Locale.ROOT).orEmpty()
        val inferredIsVideo = formatStr == "animated_video" ||
            idleCandidate.substringAfterLast('.', "").lowercase(Locale.ROOT) in VIDEO_EXTENSIONS ||
            (previewCandidate?.substringAfterLast('.', "")?.lowercase(Locale.ROOT) in VIDEO_EXTENSIONS)

        val renderFormat = when {
            inferredIsVideo -> CharacterRenderFormat.ANIMATED_VIDEO
            formatStr == "frame_sequence" -> CharacterRenderFormat.FRAME_SEQUENCE
            else -> CharacterRenderFormat.MESH_RIGGED_2D
        }

        val id = root?.optString("id", folderName)?.ifBlank { folderName } ?: folderName
        val defaultName = root?.optString("name", "")?.ifBlank { null }
            ?: folderName.replace('_', ' ').split(' ').filter { it.isNotBlank() }
                .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase() } }
        val subtitle = root?.optString("subtitle", "")?.ifBlank { null }
            ?: if (renderFormat == CharacterRenderFormat.ANIMATED_VIDEO) "Live Motion Video Loop" else "Rigged Full-Body 2D Character"
        val auraColor = root?.optString("auraColor", "#6366F1")?.ifBlank { "#6366F1" } ?: "#6366F1"

        val rigJson = root?.optJSONObject("rig")
        val rig = if (rigJson != null) {
            CharacterRigConfig(
                spineX = rigJson.optDouble("spineX", 0.50).toFloat(),
                neckY = rigJson.optDouble("neckY", 0.18).toFloat(),
                eyeLeftX = rigJson.optDouble("eyeLeftX", 0.465).toFloat(),
                eyeLeftY = rigJson.optDouble("eyeLeftY", 0.125).toFloat(),
                eyeRightX = rigJson.optDouble("eyeRightX", 0.535).toFloat(),
                eyeRightY = rigJson.optDouble("eyeRightY", 0.125).toFloat(),
                eyeW = rigJson.optDouble("eyeW", 0.038).toFloat(),
                eyeH = rigJson.optDouble("eyeH", 0.014).toFloat(),
                mouthX = rigJson.optDouble("mouthX", 0.50).toFloat(),
                mouthY = rigJson.optDouble("mouthY", 0.155).toFloat(),
                mouthW = rigJson.optDouble("mouthW", 0.038).toFloat(),
                mouthH = rigJson.optDouble("mouthH", 0.013).toFloat(),
                hasHairPhysics = rigJson.optBoolean("hasHairPhysics", renderFormat == CharacterRenderFormat.MESH_RIGGED_2D),
                hasClothPhysics = rigJson.optBoolean("hasClothPhysics", renderFormat == CharacterRenderFormat.MESH_RIGGED_2D),
                hasBlinking = rigJson.optBoolean("hasBlinking", renderFormat == CharacterRenderFormat.MESH_RIGGED_2D),
                hasGaze = rigJson.optBoolean("hasGaze", renderFormat == CharacterRenderFormat.MESH_RIGGED_2D),
                hasMouthOverlay = rigJson.optBoolean("hasMouthOverlay", renderFormat == CharacterRenderFormat.MESH_RIGGED_2D)
            )
        } else {
            CharacterRigConfig(
                hasHairPhysics = renderFormat == CharacterRenderFormat.MESH_RIGGED_2D,
                hasClothPhysics = renderFormat == CharacterRenderFormat.MESH_RIGGED_2D,
                hasBlinking = renderFormat == CharacterRenderFormat.MESH_RIGGED_2D,
                hasGaze = renderFormat == CharacterRenderFormat.MESH_RIGGED_2D,
                hasMouthOverlay = renderFormat == CharacterRenderFormat.MESH_RIGGED_2D
            )
        }

        val capJson = root?.optJSONObject("capabilities")
        val exprSet = parseExpressionsSet(capJson?.optJSONArray("expressions"), renderFormat)
        val soundFile = entries.firstOrNull {
            val ext = it.substringAfterLast('.', "").lowercase(Locale.ROOT)
            ext in setOf("mp3", "wav", "ogg", "m4a")
        } ?: ""

        val capabilities = CharacterCapabilities(
            supportsLipSync = capJson?.optBoolean("lipSync", renderFormat != CharacterRenderFormat.ANIMATED_VIDEO)
                ?: (renderFormat != CharacterRenderFormat.ANIMATED_VIDEO),
            supportsIdleAnimation = capJson?.optBoolean("idleAnimation", true) ?: true,
            supportsSpeakingAnimation = capJson?.optBoolean("speakingAnimation", true) ?: true,
            supportsListeningAnimation = capJson?.optBoolean("listeningAnimation", true) ?: true,
            supportsThinkingAnimation = capJson?.optBoolean("thinkingAnimation", true) ?: true,
            supportsBlinking = rig.hasBlinking,
            supportsGaze = rig.hasGaze,
            supportsHairPhysics = rig.hasHairPhysics,
            supportsClothPhysics = rig.hasClothPhysics,
            supportedExpressions = exprSet,
            supportsScaleEdit = capJson?.optBoolean("scaleEdit", true) ?: true,
            supportsPositionEdit = capJson?.optBoolean("positionEdit", true) ?: true,
            supportsSpeedEdit = capJson?.optBoolean("speedEdit", true) ?: true,
            supportsTransitionEdit = capJson?.optBoolean("transitionEdit", renderFormat == CharacterRenderFormat.MESH_RIGGED_2D)
                ?: (renderFormat == CharacterRenderFormat.MESH_RIGGED_2D),
            supportsSoundAssets = soundFile.isNotBlank() || (capJson?.optBoolean("soundAssets", false) ?: false)
        )

        val files = CharacterAnimationFiles(
            baseDirOrAssetFolder = basePath,
            previewFile = previewCandidate.orEmpty(),
            spriteFile = spriteCandidate.orEmpty(),
            idleFile = idleCandidate,
            speakingFile = root?.optString("speaking", "")?.takeIf { it in entries }.orEmpty(),
            listeningFile = root?.optString("listening", "")?.takeIf { it in entries }.orEmpty(),
            thinkingFile = root?.optString("thinking", "")?.takeIf { it in entries }.orEmpty(),
            soundAssetFile = soundFile
        )

        val customization = deserializeCustomization(savedOverrideJson, auraColor)

        return CharacterTemplate(
            id = id,
            folderName = folderName,
            sourceType = sourceType,
            defaultName = defaultName,
            subtitle = subtitle,
            renderFormat = renderFormat,
            defaultAuraColorHex = auraColor,
            rig = rig,
            capabilities = capabilities,
            files = files,
            customization = customization,
            validationWarnings = warnings
        )
    }

    private fun parseExpressionsSet(arr: JSONArray?, format: CharacterRenderFormat): Set<CharacterExpression> {
        if (arr == null) {
            return if (format == CharacterRenderFormat.ANIMATED_VIDEO) emptySet()
            else CharacterExpression.values().toSet()
        }
        val out = linkedSetOf<CharacterExpression>()
        for (i in 0 until arr.length()) {
            val raw = arr.optString(i, "").trim().uppercase(Locale.ROOT)
            runCatching { CharacterExpression.valueOf(raw) }.getOrNull()?.let { out.add(it) }
        }
        return out
    }

    fun serializeCustomization(c: CharacterCustomization): String = JSONObject().apply {
        put("customName", c.customName)
        put("customPreviewPath", c.customPreviewPath)
        put("scale", c.scale.toDouble())
        put("offsetXNorm", c.offsetXNorm.toDouble())
        put("offsetYNorm", c.offsetYNorm.toDouble())
        put("animSpeed", c.animSpeed.toDouble())
        put("idleIntensity", c.idleIntensity.toDouble())
        put("speakingIntensity", c.speakingIntensity.toDouble())
        put("listeningIntensity", c.listeningIntensity.toDouble())
        put("lipSyncSensitivity", c.lipSyncSensitivity.toDouble())
        put("transitionMs", c.transitionMs)
        put("preferredExpression", c.preferredExpression.name)
        put("blinkingEnabled", c.blinkingEnabled)
        put("gazeEnabled", c.gazeEnabled)
        put("hairPhysicsEnabled", c.hairPhysicsEnabled)
        put("clothPhysicsEnabled", c.clothPhysicsEnabled)
        put("lipSyncEnabled", c.lipSyncEnabled)
        put("auraColorHex", c.auraColorHex)
        put("auraIntensity", c.auraIntensity.toDouble())
        put("particlesEnabled", c.particlesEnabled)
        c.calibratedRig?.let { put("calibratedRig", serializeRigJson(it)) }
        put("calibratedImageKey", c.calibratedImageKey)
        put("calibrationSource", c.calibrationSource)
    }.toString()

    fun saveManualCalibration(
        context: Context,
        characterId: String,
        rig: CharacterRigConfig,
        imageKey: String = "",
        prefs: AppPreferences = JarvisApp.instance.preferences
    ): CharacterTemplate? {
        if (_templates.value.isEmpty()) refreshCatalog(context, prefs)
        val cur = _templates.value.firstOrNull { it.id == characterId } ?: return null
        val sanitized = AvatarPositionController.sanitizeRig(rig)
        val updatedCust = cur.customization.copy(
            calibratedRig = sanitized,
            calibratedImageKey = imageKey.ifBlank { cur.customization.calibratedImageKey },
            calibrationSource = "manual"
        )
        return saveCustomization(context, characterId, updatedCust, prefs)
    }

    private fun serializeRigJson(r: CharacterRigConfig): JSONObject = JSONObject().apply {
        put("spineX", r.spineX.toDouble())
        put("neckY", r.neckY.toDouble())
        put("eyeLeftX", r.eyeLeftX.toDouble())
        put("eyeLeftY", r.eyeLeftY.toDouble())
        put("eyeRightX", r.eyeRightX.toDouble())
        put("eyeRightY", r.eyeRightY.toDouble())
        put("eyeW", r.eyeW.toDouble())
        put("eyeH", r.eyeH.toDouble())
        put("mouthX", r.mouthX.toDouble())
        put("mouthY", r.mouthY.toDouble())
        put("mouthW", r.mouthW.toDouble())
        put("mouthH", r.mouthH.toDouble())
        put("hasHairPhysics", r.hasHairPhysics)
        put("hasClothPhysics", r.hasClothPhysics)
        put("hasBlinking", r.hasBlinking)
        put("hasGaze", r.hasGaze)
        put("hasMouthOverlay", r.hasMouthOverlay)
    }

    private fun deserializeRigJson(o: JSONObject?): CharacterRigConfig? {
        if (o == null) return null
        return AvatarPositionController.sanitizeRig(
            CharacterRigConfig(
                spineX = o.optDouble("spineX", 0.50).toFloat(),
                neckY = o.optDouble("neckY", 0.18).toFloat(),
                eyeLeftX = o.optDouble("eyeLeftX", 0.465).toFloat(),
                eyeLeftY = o.optDouble("eyeLeftY", 0.125).toFloat(),
                eyeRightX = o.optDouble("eyeRightX", 0.535).toFloat(),
                eyeRightY = o.optDouble("eyeRightY", 0.125).toFloat(),
                eyeW = o.optDouble("eyeW", 0.038).toFloat(),
                eyeH = o.optDouble("eyeH", 0.014).toFloat(),
                mouthX = o.optDouble("mouthX", 0.50).toFloat(),
                mouthY = o.optDouble("mouthY", 0.155).toFloat(),
                mouthW = o.optDouble("mouthW", 0.038).toFloat(),
                mouthH = o.optDouble("mouthH", 0.013).toFloat(),
                hasHairPhysics = o.optBoolean("hasHairPhysics", true),
                hasClothPhysics = o.optBoolean("hasClothPhysics", true),
                hasBlinking = o.optBoolean("hasBlinking", true),
                hasGaze = o.optBoolean("hasGaze", true),
                hasMouthOverlay = o.optBoolean("hasMouthOverlay", true)
            )
        )
    }

    fun deserializeCustomization(json: String?, defaultAuraColor: String): CharacterCustomization {
        if (json.isNullOrBlank()) return CharacterCustomization(auraColorHex = defaultAuraColor)
        return try {
            val o = JSONObject(json)
            val expRaw = o.optString("preferredExpression", CharacterExpression.NEUTRAL.name)
            val exp = runCatching { CharacterExpression.valueOf(expRaw) }.getOrDefault(CharacterExpression.NEUTRAL)
            CharacterCustomization(
                customName = o.optString("customName", ""),
                customPreviewPath = o.optString("customPreviewPath", ""),
                scale = o.optDouble("scale", 1.0).toFloat().coerceIn(0.6f, 1.6f),
                offsetXNorm = o.optDouble("offsetXNorm", 0.0).toFloat().coerceIn(-0.4f, 0.4f),
                offsetYNorm = o.optDouble("offsetYNorm", 0.0).toFloat().coerceIn(-0.4f, 0.4f),
                animSpeed = o.optDouble("animSpeed", 1.0).toFloat().coerceIn(0.4f, 2.2f),
                idleIntensity = o.optDouble("idleIntensity", 1.0).toFloat().coerceIn(0f, 1.6f),
                speakingIntensity = o.optDouble("speakingIntensity", 1.0).toFloat().coerceIn(0f, 1.6f),
                listeningIntensity = o.optDouble("listeningIntensity", 1.0).toFloat().coerceIn(0f, 1.6f),
                lipSyncSensitivity = o.optDouble("lipSyncSensitivity", 1.0).toFloat().coerceIn(0.4f, 2.0f),
                transitionMs = o.optInt("transitionMs", 220).coerceIn(60, 600),
                preferredExpression = exp,
                blinkingEnabled = o.optBoolean("blinkingEnabled", true),
                gazeEnabled = o.optBoolean("gazeEnabled", true),
                hairPhysicsEnabled = o.optBoolean("hairPhysicsEnabled", true),
                clothPhysicsEnabled = o.optBoolean("clothPhysicsEnabled", true),
                lipSyncEnabled = o.optBoolean("lipSyncEnabled", true),
                auraColorHex = o.optString("auraColorHex", defaultAuraColor).ifBlank { defaultAuraColor },
                auraIntensity = o.optDouble("auraIntensity", 0.85).toFloat().coerceIn(0f, 1.5f),
                particlesEnabled = o.optBoolean("particlesEnabled", true),
                calibratedRig = deserializeRigJson(o.optJSONObject("calibratedRig")),
                calibratedImageKey = o.optString("calibratedImageKey", ""),
                calibrationSource = o.optString("calibrationSource", "")
            )
        } catch (_: Exception) {
            CharacterCustomization(auraColorHex = defaultAuraColor)
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }
}
