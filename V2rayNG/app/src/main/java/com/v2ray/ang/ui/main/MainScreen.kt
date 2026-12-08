package com.v2ray.ang.ui.main

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.v2ray.ang.R
import com.v2ray.ang.fmt.CustomFmt
import com.v2ray.ang.dto.entities.SubscriptionItem
import com.v2ray.ang.handler.AngConfigManager
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.ui.ScannerActivity
import com.v2ray.ang.ui.theme.ProxymaTheme
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val PROXYMA_SUB_BASE_URL = com.v2ray.ang.BuildConfig.SUB_BASE_URL
private const val TELEGRAM_BOT_DEEP_LINK = "tg://resolve?domain=ProxymaVPN_robot&start=app_login"
private const val FULL_TELEGRAM_BOT_URL = "https://t.me/ProxymaVPN_robot"
private const val FULL_PRIVACY_POLICY_URL = "https://github.com/Stazgi/Proxyma-Connect/blob/master/PRIVACY.md"

private val AccentIndigo = Color(0xFF6366F1)
private val ConnectedGreen = Color(0xFF10B981)

private data class SubscriptionFetchResult(
    val payload: String,
    val title: String?,
    val userInfoText: String?,
    val remainingRatio: Float? = null
)

private fun decodeBase64Safe(raw: String): String {
    val cleanBase64 = raw.replace("\\s".toRegex(), "")
    return try {
        String(
            android.util.Base64.decode(
                cleanBase64,
                android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP
            ),
            Charsets.UTF_8
        )
    } catch (_: Exception) {
        String(android.util.Base64.decode(cleanBase64, android.util.Base64.DEFAULT), Charsets.UTF_8)
    }
}
private fun fetchSubscription(
    url: String,
    deviceHwid: String,
    deviceModel: String,
    osVersion: String
): SubscriptionFetchResult {
    val connection = URL(url).openConnection() as java.net.HttpURLConnection
    try {
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        val isProxyma = url.contains("proxymavpn", ignoreCase = true)
        connection.setRequestProperty("User-Agent", "Happ/2.0.0")
        connection.setRequestProperty("Accept-Encoding", "gzip")
        connection.setRequestProperty("X-HWID", deviceHwid)
        connection.setRequestProperty("X-Device-Model", deviceModel)
        connection.setRequestProperty("X-Device-OS", "Android")
        connection.setRequestProperty("X-Ver-OS", osVersion)

        val inputStream = connection.inputStream
        val contentEncoding = connection.contentEncoding
        val userInfoHeader = connection.getHeaderField("Subscription-Userinfo").orEmpty()
        val rawTitleHeader = connection.getHeaderField("Profile-Title").orEmpty().trim()

        val rawDecodedTitle = when {
            rawTitleHeader.startsWith("base64:", ignoreCase = true) -> {
                runCatching { decodeBase64Safe(rawTitleHeader.substringAfter(":")) }.getOrNull()?.trim()
            }
            rawTitleHeader.contains("%") -> {
                runCatching { java.net.URLDecoder.decode(rawTitleHeader, "UTF-8") }.getOrNull()?.trim()
            }
            rawTitleHeader.isNotEmpty() -> rawTitleHeader
            else -> null
        }
        val parsedTitle = rawDecodedTitle?.takeIf { title ->
            title.isNotBlank() && !title.contains('\uFFFD') && title.none { it.isISOControl() }
        }

        val stream = if ("gzip".equals(contentEncoding, ignoreCase = true)) {
            java.util.zip.GZIPInputStream(inputStream)
        } else {
            inputStream
        }
        val rawBody = stream.bufferedReader().use { it.readText() }.trim()

        var parsedUserInfo: String? = null
        var remainingRatio: Float? = null
        if (userInfoHeader.isNotEmpty()) {
            val infoMap = userInfoHeader.split(";")
                .mapNotNull { part ->
                    val kv = part.trim().split("=")
                    if (kv.size == 2) kv[0].lowercase() to (kv[1].toLongOrNull() ?: 0L) else null
                }.toMap()
            val usedBytes = (infoMap["upload"] ?: 0L) + (infoMap["download"] ?: 0L)
            val totalBytes = infoMap["total"] ?: 0L
            val expireSec = infoMap["expire"] ?: 0L

            if (totalBytes > 0L || usedBytes > 0L || expireSec > 0L) {
                val gbDiv = 1024.0 * 1024.0 * 1024.0
                val trafficText = if (totalBytes > 0L) {
                    val leftBytes = (totalBytes - usedBytes).coerceAtLeast(0L)
                    val leftGb = leftBytes / gbDiv
                    val totalGb = totalBytes / gbDiv
                    remainingRatio = (leftBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                    String.format(Locale.US, "Остаток: %.2f из %.2f ГБ", leftGb, totalGb)
                } else {
                    val usedGb = usedBytes / gbDiv
                    String.format(Locale.US, "Использовано: %.2f ГБ", usedGb)
                }

                val dateText = if (expireSec > 0L) {
                    val sdf = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
                    " • До ${sdf.format(Date(expireSec * 1000L))}"
                } else if (isProxyma) {
                    " • Сброс раз в 30 дн."
                } else {
                    ""
                }
                parsedUserInfo = "$trafficText$dateText"
            }
        }
                val payload = if (rawBody.contains("://") || rawBody.startsWith("{") || rawBody.startsWith("[")) {
            rawBody
        } else {
            decodeBase64Safe(rawBody)
        }

        return SubscriptionFetchResult(
            payload = payload,
            title = parsedTitle?.takeIf { it.isNotBlank() },
            userInfoText = parsedUserInfo,
            remainingRatio = remainingRatio
        )
    } finally {
        connection.disconnect()
    }
}

@Composable
fun MainScreen(
    mainViewModel: MainViewModel,
    onAction: (MainAction) -> Unit,
    onNavigate: (MainDestination) -> Unit,
) {
    val uiState by mainViewModel.uiState.collectAsStateWithLifecycle()
    val isLoading by mainViewModel.isLoading.collectAsStateWithLifecycle()
    val groups = uiState.groups
    val activeGroup = groups.firstOrNull { it.id == uiState.selectedGroupId } ?: groups.firstOrNull()
    val activeServersState = if (activeGroup != null) {
        mainViewModel.serversForGroup(activeGroup.id).collectAsStateWithLifecycle()
    } else {
        remember { mutableStateOf(emptyList()) }
    }
    val allServers = activeServersState.value

    val isRunning = uiState.isRunning
    val selectedGuid = uiState.selectedGuid
    val statusText = mainViewModel.formatStatus(uiState.status)

    LaunchedEffect(groups, uiState.selectedGroupId) {
        if (groups.isNotEmpty() && (uiState.selectedGroupId.isEmpty() || groups.none { it.id == uiState.selectedGroupId })) {
            onAction(MainAction.SelectGroup(groups.first().id))
        }
    }

    LaunchedEffect(allServers, selectedGuid) {
        if (allServers.isNotEmpty() && (selectedGuid.isNullOrEmpty() || allServers.none { it.guid == selectedGuid })) {
            onAction(MainAction.SelectServer(allServers.first().guid))
        }
    }

    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val deviceHwid = remember {
        android.provider.Settings.Secure.getString(
            context.contentResolver,
            android.provider.Settings.Secure.ANDROID_ID
        ) ?: "android-unknown"
    }
    val deviceModel = remember { "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim() }
    val osVersion = remember { android.os.Build.VERSION.RELEASE ?: "14" }

    var showKeyDialog by remember { mutableStateOf(false) }
    var showVpnDisclosure by remember { mutableStateOf(false) }
    var hasAcceptedDisclosure by remember {
        mutableStateOf(MmkvManager.decodeSettingsBool("vpn_disclosure_accepted", false))
    }

    fun activateKey(rawUuid: String) {
        val cleanKey = rawUuid.trim()
        if (cleanKey.isEmpty()) return

        scope.launch(Dispatchers.IO) {
            try {
                val directSchemes = listOf(
                    "vless://", "vmess://", "trojan://", "ss://",
                    "hy2://", "hysteria2://", "wireguard://", "tuic://", "socks://"
                )
                val isDirectLink = cleanKey.lines().any { line ->
                    val l = line.trim().lowercase()
                    directSchemes.any { l.startsWith(it) }
                }

                    val isExternalUrl = !isDirectLink && (
                    cleanKey.startsWith("http://", ignoreCase = true) ||
                    cleanKey.startsWith("https://", ignoreCase = true) ||
                    (cleanKey.contains(".") && cleanKey.contains("/"))
                )

                val (decodedText, importGroupId) = when {
                    isDirectLink -> {
                        val existingManual = MmkvManager.decodeSubscriptions().find {
                            it.subscription.url.isEmpty() && it.subscription.remarks == "Мои ключи"
                        }
                        val manualId = if (existingManual != null) {
                            existingManual.guid
                        } else {
                            val newId = Utils.getUuid()
                            MmkvManager.encodeSubscription(
                                newId,
                                SubscriptionItem(remarks = "Мои ключи", url = "")
                            )
                            newId
                        }
                        Pair(cleanKey, manualId)
                    }
                    isExternalUrl -> {
                        val fullUrl = if (cleanKey.startsWith("http", ignoreCase = true)) cleanKey else "https://$cleanKey"
                        val isProxyma = fullUrl.contains("proxymavpn", ignoreCase = true)
                        if (isProxyma) {
                            MmkvManager.encodeSettings("proxyma_last_key", fullUrl)
                        }
                        val fetchRes = fetchSubscription(fullUrl, deviceHwid, deviceModel, osVersion)
                        val existingSub = MmkvManager.decodeSubscriptions().find { it.subscription.url == fullUrl }
                        val defaultTitle = if (isProxyma) {
                            "ProxymaVPN | Подписка"
                        } else {
                            fetchRes.title ?: (android.net.Uri.parse(fullUrl).host ?: "Подписка")
                        }
                        val subIdForUrl = if (existingSub != null) {
                            if (fetchRes.title != null && existingSub.subscription.remarks != fetchRes.title && !isProxyma) {
                                MmkvManager.encodeSubscription(
                                    existingSub.guid,
                                    existingSub.subscription.copy(remarks = fetchRes.title)
                                )
                            }
                            existingSub.guid
                        } else {
                            val newId = Utils.getUuid()
                            MmkvManager.encodeSubscription(
                                newId,
                                SubscriptionItem(remarks = defaultTitle, url = fullUrl)
                            )
                            newId
                        }
                        fetchRes.userInfoText?.let { info ->
                            MmkvManager.encodeSettings("sub_info_$subIdForUrl", info)
                        }
                        MmkvManager.encodeSettings("sub_ratio_$subIdForUrl", (fetchRes.remainingRatio ?: -1f).toString())
                        Pair(fetchRes.payload, subIdForUrl)
                    }
                    else -> {
                        MmkvManager.encodeSettings("proxyma_last_key", cleanKey)
                        val existingProxyma = MmkvManager.decodeSubscriptions().find {
                            it.subscription.remarks.contains("Proxyma", ignoreCase = true) || it.subscription.url.contains("proxymavpn")
                        }
                        val proxymaId = if (existingProxyma != null) {
                            existingProxyma.guid
                        } else {
                            val newId = Utils.getUuid()
                            MmkvManager.encodeSubscription(
                                newId,
                                SubscriptionItem(remarks = "ProxymaVPN | Подписка", url = "$PROXYMA_SUB_BASE_URL${cleanKey.take(16)}")
                            )
                            newId
                        }

                        val subId = cleanKey.take(16)
                        val fetchRes = if (subId == cleanKey) {
                            fetchSubscription("$PROXYMA_SUB_BASE_URL$cleanKey", deviceHwid, deviceModel, osVersion)
                        } else {
                            try {
                                fetchSubscription("$PROXYMA_SUB_BASE_URL$subId", deviceHwid, deviceModel, osVersion)
                            } catch (_: Exception) {
                                fetchSubscription("$PROXYMA_SUB_BASE_URL$cleanKey", deviceHwid, deviceModel, osVersion)
                            }
                        }
                        fetchRes.userInfoText?.let { info ->
                            MmkvManager.encodeSettings("sub_info_$proxymaId", info)
                        }
                        MmkvManager.encodeSettings("sub_ratio_$proxymaId", (fetchRes.remainingRatio ?: -1f).toString())
                        Pair(fetchRes.payload, proxymaId)
                    }
                }

                val finalGroupId = importGroupId
                val trimmedDecoded = decodedText.trim()
                var totalImported = 0

                if (!isDirectLink) {
                    MmkvManager.removeServerViaSubid(finalGroupId)
                }
                    if (trimmedDecoded.startsWith("[")) {
                    val arr = org.json.JSONArray(trimmedDecoded)
                    val usedRemarks = mutableSetOf<String>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val rawRemark = obj.optString("remarks").trim().ifEmpty { "Локация ${i + 1}" }
                        var uniqueRemark = rawRemark
                        var suffix = 2
                        while (!usedRemarks.add(uniqueRemark)) {
                            uniqueRemark = "$rawRemark ($suffix)"
                            suffix++
                        }

                        val cleanObj = org.json.JSONObject(
                            obj.toString().replace(Regex("\"serverName\"\\s*:\\s*\"\\s+"), "\"serverName\": \"")
                        )
                        cleanObj.remove("remarks")

                        val beforeGuids = MmkvManager.decodeServerList(finalGroupId).toSet()
                        val orphanBefore = MmkvManager.decodeServerList("").toSet()

                        val (c, _) = AngConfigManager.importBatchConfig(
                            server = cleanObj.toString(),
                            subid = finalGroupId,
                            append = true
                        )
                        totalImported += c

                        MmkvManager.decodeServerList("")
                            .filter { it !in orphanBefore }
                            .forEach { orphanGuid ->
                                val cfg = MmkvManager.decodeServerConfig(orphanGuid)
                                if (cfg != null) {
                                    cfg.subscriptionId = finalGroupId
                                    cfg.remarks = uniqueRemark
                                    MmkvManager.encodeServerConfig(orphanGuid, cfg)
                                }
                            }

                        MmkvManager.decodeServerList(finalGroupId)
                            .filter { it !in beforeGuids }
                            .forEach { newGuid ->
                                val cfg = MmkvManager.decodeServerConfig(newGuid)
                                if (cfg != null) {
                                    cfg.remarks = uniqueRemark
                                    MmkvManager.encodeServerConfig(newGuid, cfg)
                                }
                            }
                        }
                
                    } else if (trimmedDecoded.startsWith("{")) {
                    val obj = org.json.JSONObject(trimmedDecoded)
                    val remark = obj.optString("remarks").trim().ifEmpty { "Сервер" }
                    val cleanObj = org.json.JSONObject(
                        obj.toString().replace(Regex("\"serverName\"\\s*:\\s*\"\\s+"), "\"serverName\": \"")
                    )
                    cleanObj.remove("remarks")
                    val beforeGuids = MmkvManager.decodeServerList(finalGroupId).toSet()
                    val (c, _) = AngConfigManager.importBatchConfig(
                        server = cleanObj.toString(),
                        subid = finalGroupId,
                        append = true
                    )
                    totalImported += c
                    MmkvManager.decodeServerList(finalGroupId)
                        .filter { it !in beforeGuids }
                        .forEach { newGuid ->
                            val cfg = MmkvManager.decodeServerConfig(newGuid)
                            if (cfg != null) {
                                cfg.remarks = remark
                                MmkvManager.encodeServerConfig(newGuid, cfg)
                            }
                        }
                } else {
                    val payloadToImport = trimmedDecoded.lineSequence()
                        .map { it.trim() }
                        .filter { line ->
                            val l = line.lowercase()
                            directSchemes.any { l.startsWith(it) }
                        }
                        .joinToString("\n")

                    if (payloadToImport.isNotEmpty()) {
                        val (c, _) = AngConfigManager.importBatchConfig(
                            server = payloadToImport,
                            subid = finalGroupId,
                            append = true
                        )
                        totalImported += c
                    }
                }
                
                if (totalImported > 0) {
                    val importedServers = MmkvManager.decodeServerList(finalGroupId)
                    withContext(Dispatchers.Main) {
                        onAction(MainAction.RefreshGroups)
                        kotlinx.coroutines.delay(80)
                        onAction(MainAction.SelectGroup(finalGroupId))
                        importedServers.firstOrNull()?.let { firstGuid ->
                            onAction(MainAction.SelectServer(firstGuid))
                        }
                        android.widget.Toast.makeText(
                            context,
                            "Добавлено локаций: $totalImported",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(
                            context,
                            "Ключ не найден или недействителен",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } catch (e: FileNotFoundException) {
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(
                        context,
                        "Ключ не найден или срок его действия истек",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
                            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(
                        context,
                        "Ошибка сети: ${e.message}",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    val activity = context as? MainActivity
    val incomingKey = activity?.incomingAuthKey?.value
    LaunchedEffect(incomingKey) {
        if (!incomingKey.isNullOrEmpty()) {
            activity.incomingAuthKey.value = null
            showKeyDialog = false
            activateKey(incomingKey)
        }
    }

    val qrScannerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scannedText = result.data?.getStringExtra("SCAN_RESULT")?.trim().orEmpty()
            if (scannedText.isNotEmpty()) {
                showKeyDialog = false
                activateKey(scannedText)
            }
        }
    }

    fun launchQrScanner() {
        qrScannerLauncher.launch(Intent(context, ScannerActivity::class.java))
    }

    if (showKeyDialog) {
        KeyInputDialog(
            isLoading = isLoading,
            onDismiss = { showKeyDialog = false },
            onScanQr = { launchQrScanner() },
            onActivate = { uuid ->
                activateKey(uuid)
                showKeyDialog = false
            }
        )
    }

    if (showVpnDisclosure) {
        VpnDisclosureDialog(
            onAccept = {
                MmkvManager.encodeSettings("vpn_disclosure_accepted", true)
                hasAcceptedDisclosure = true
                showVpnDisclosure = false
                onAction(MainAction.ToggleService)
            },
            onDecline = { showVpnDisclosure = false },
            onOpenPrivacy = { Utils.openUri(context, FULL_PRIVACY_POLICY_URL) }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(ProxymaTheme.colors.bgTop, ProxymaTheme.colors.bgBottom)
                )
            )
            .systemBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(ProxymaTheme.colors.accentCyan, AccentIndigo)
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("P", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text("Proxyma Connect", color = ProxymaTheme.colors.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Text("Подключено", color = ProxymaTheme.colors.accentCyan, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }

                Row {
                    IconButton(onClick = { showKeyDialog = true }) {
                        Icon(painter = painterResource(R.drawable.ic_add_24dp), contentDescription = "Добавить", tint = ProxymaTheme.colors.textPrimary)
                    }
                    IconButton(onClick = { onNavigate(MainDestination.Settings) }) {
                        Icon(painter = painterResource(R.drawable.ic_settings_24dp), contentDescription = "Настройки", tint = ProxymaTheme.colors.textPrimary)
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            val hasAnyServers = remember(groups, allServers) {
                allServers.isNotEmpty() || groups.any { MmkvManager.decodeServerList(it.id).isNotEmpty() }
            }

            if (!hasAnyServers && !isLoading) {
                
                EmptyActivationCard(
                    onScanQr = { launchQrScanner() },
                    onActivate = { uuid -> activateKey(uuid) }
                )
            } else {
                Spacer(modifier = Modifier.height(8.dp))

                PowerConnectButton(
                    isRunning = isRunning,
                    isLoading = isLoading,
                    statusText = statusText,
                    onToggle = {
                        if (!isRunning && !hasAcceptedDisclosure) {
                            showVpnDisclosure = true
                        } else {
                            onAction(MainAction.ToggleService)
                        }
                    },
                    onTestPing = { onAction(MainAction.TestCurrentServer) }
                )

                Spacer(modifier = Modifier.height(18.dp))

                val expandedGroups = remember { mutableStateMapOf<String, Boolean>() }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "ТЕКУЩИЙ ПРОВАЙДЕР",
                        color = ProxymaTheme.colors.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )
                    TextButton(
                        onClick = { onAction(MainAction.TestRealAllServers) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text("Проверить пинг", color = ProxymaTheme.colors.accentCyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                val serversByGroup = groups.associate { group ->
                    group.id to mainViewModel.serversForGroup(group.id).collectAsStateWithLifecycle().value
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    groups.forEach { group ->
                        val groupServers = serversByGroup[group.id].orEmpty()
                        if (groupServers.isEmpty() && group.remarks.equals("Default", ignoreCase = true) && groups.size > 1) return@forEach
                        
                        val isExpanded = expandedGroups[group.id] ?: (group.id == activeGroup?.id)

                        item(key = "header_${group.id}") {
                            val title = if (group.remarks.isBlank() || group.remarks.equals("Default", ignoreCase = true)) {
                                "ProxymaVPN | Подписка"
                            } else {
                                group.remarks
                            }
                            val isProxyma = title.contains("Proxyma", ignoreCase = true)
                            val subInfo = MmkvManager.decodeSettingsString("sub_info_${group.id}").orEmpty()
                            val subRatio = MmkvManager.decodeSettingsString("sub_ratio_${group.id}")?.toFloatOrNull() ?: -1f

                            Surface(
                                color = ProxymaTheme.colors.cardSurface,
                                border = BorderStroke(1.dp, ProxymaTheme.colors.cardBorder),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { expandedGroups[group.id] = !isExpanded }
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                        Icon(
                                            imageVector = if (isExpanded) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp,
                                            contentDescription = null,
                                            tint = ProxymaTheme.colors.accentCyan
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = title,
                                                color = ProxymaTheme.colors.textPrimary,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = if (subInfo.isNotEmpty()) subInfo else "Локаций: ${groupServers.size}",
                                                color = ProxymaTheme.colors.textSecondary,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (subRatio in 0f..1f) {
                                                Spacer(modifier = Modifier.height(6.dp))
                                                val barColor = when {
                                                    subRatio > 0.25f -> ProxymaTheme.colors.accentCyan
                                                    subRatio > 0.10f -> Color(0xFFFBBF24)
                                                    else -> Color(0xFFEF4444)
                                                }
                                                LinearProgressIndicator(
                                                    progress = { subRatio },
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(4.dp)
                                                        .clip(CircleShape),
                                                    color = barColor,
                                                    trackColor = ProxymaTheme.colors.cardBorder.copy(alpha = 0.5f),
                                                )
                                            }
                                        }
                                    }

                                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                        IconButton(
                                            onClick = {
                                                val subUrl = MmkvManager.decodeSubscriptions()
                                                    .find { it.guid == group.id }?.subscription?.url.orEmpty()
                                                if (isProxyma) {
                                                    val saved = MmkvManager.decodeSettingsString("proxyma_last_key").orEmpty()
                                                    if (saved.isNotEmpty()) activateKey(saved)
                                                    else if (subUrl.isNotEmpty()) activateKey(subUrl)
                                                } else if (subUrl.isNotEmpty()) {
                                                    activateKey(subUrl)
                                                }
                                            },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(Icons.Rounded.Refresh, contentDescription = "Обновить", tint = ProxymaTheme.colors.accentCyan, modifier = Modifier.size(17.dp))
                                        }
                                        IconButton(
                                            onClick = {
                                                if (isProxyma) MmkvManager.encodeSettings("proxyma_last_key", "")
                                                MmkvManager.encodeSettings("sub_info_${group.id}", "")
                                                MmkvManager.encodeSettings("sub_ratio_${group.id}", "")
                                                scope.launch(Dispatchers.IO) {
                                                    SettingsManager.removeSubscriptionWithDefault(group.id)
                                                    val remainingGroups = MmkvManager.decodeSubscriptions()
                                                    if (remainingGroups.isEmpty()) {
                                                        MmkvManager.removeAllServer()
                                                    }
                                                    withContext(Dispatchers.Main) {
                                                        val nextId = remainingGroups.firstOrNull()?.guid.orEmpty()
                                                        if (nextId.isNotEmpty()) {
                                                            onAction(MainAction.SelectGroup(nextId))
                                                        }
                                                        onAction(MainAction.RefreshGroups)
                                                    }
                                                }
                                            },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Удалить", tint = Color(0xFFEF4444), modifier = Modifier.size(17.dp))
                                        }
                                    }
                                }
                            }
                        }

                        if (isExpanded) {
                            items(groupServers, key = { "${group.id}_${it.guid}" }) { server ->
                                val isSelected = server.guid == selectedGuid
                                val protoLabel = remember(server.profile) {
                                    val raw = server.profile.configType.name
                                    if (raw.equals("CUSTOM", ignoreCase = true)) {
                                        val desc = server.profile.description.orEmpty()
                                        if (desc.contains("ws", ignoreCase = true)) "VLESS • WS • TLS"
                                        else "VLESS • REALITY"
                                    } else {
                                        raw.uppercase()
                                    }
                                }
                                ServerLocationCard(
                                    name = server.profile.remarks.ifBlank { "Сервер Proxyma" },
                                    protocol = protoLabel,
                                    delayMillis = server.testDelayMillis,
                                    isSelected = isSelected,
                                    onClick = {
                                        if (uiState.selectedGroupId != group.id) {
                                            onAction(MainAction.SelectGroup(group.id))
                                        }
                                        onAction(MainAction.SelectServer(server.guid))
                                    }
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { showKeyDialog = true },
                        colors = ButtonDefaults.buttonColors(containerColor = ProxymaTheme.colors.cardSurface),
                        border = BorderStroke(1.dp, ProxymaTheme.colors.cardBorder),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f).height(46.dp)
                    ) {
                        Text("+ Добавить", color = ProxymaTheme.colors.accentCyan, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = {
                            clipboard.getText()?.text?.let { activateKey(it) }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ProxymaTheme.colors.cardSurface),
                        border = BorderStroke(1.dp, ProxymaTheme.colors.cardBorder),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f).height(46.dp)
                    ) {
                        Text("Вставить", color = ProxymaTheme.colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
@Composable
private fun EmptyActivationCard(
    onScanQr: () -> Unit,
    onActivate: (String) -> Unit
) {
    var inputKey by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = ProxymaTheme.colors.cardSurface,
            border = BorderStroke(1.dp, ProxymaTheme.colors.cardBorder)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(text = "🗂️", fontSize = 36.sp)
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Активация доступа",
                    color = ProxymaTheme.colors.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Получите ключ в Telegram-боте, вставьте из буфера или отсканируйте QR-код",
                    color = ProxymaTheme.colors.textSecondary,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(18.dp))
                OutlinedButton(
                    onClick = {
                        try {
                            val intent = Intent(
                                Intent.ACTION_VIEW,
                                android.net.Uri.parse(TELEGRAM_BOT_DEEP_LINK)
                            )
                            context.startActivity(intent)
                        } catch (_: Exception) {
                            Utils.openUri(context, FULL_TELEGRAM_BOT_URL)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, ProxymaTheme.colors.accentCyan)
                ) {
                    Text(
                        text = "✈ Войти через Telegram",
                        color = ProxymaTheme.colors.accentCyan,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                OutlinedTextField(
                    value = inputKey,
                    onValueChange = { inputKey = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = {
                        Text(
                            "Введите ключ доступа или ссылку",
                            color = ProxymaTheme.colors.textSecondary,
                            fontSize = 13.sp
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = ProxymaTheme.colors.textPrimary,
                        unfocusedTextColor = ProxymaTheme.colors.textPrimary,
                        focusedBorderColor = ProxymaTheme.colors.accentCyan,
                        unfocusedBorderColor = ProxymaTheme.colors.cardBorder,
                        cursorColor = ProxymaTheme.colors.accentCyan
                    )
                )
                                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = { clipboard.getText()?.text?.let { inputKey = it.trim() } }
                    ) {
                        Text("Из буфера", color = ProxymaTheme.colors.accentCyan, fontSize = 13.sp)
                    }
                    TextButton(
                        onClick = onScanQr
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painter = painterResource(R.drawable.ic_scan_24dp),
                                contentDescription = "Сканировать QR",
                                tint = ProxymaTheme.colors.accentCyan,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Сканировать QR", color = ProxymaTheme.colors.accentCyan, fontSize = 13.sp)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Button(
                    onClick = { onActivate(inputKey) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentIndigo)
                ) {
                    Text(
                        text = "Активировать ключ",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                TextButton(
                    onClick = { Utils.openUri(context, FULL_PRIVACY_POLICY_URL) }
                ) {
                    Text(
                        text = "Политика конфиденциальности",
                        color = ProxymaTheme.colors.textSecondary,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun PowerConnectButton(
    isRunning: Boolean,
    isLoading: Boolean,
    statusText: String,
    onToggle: () -> Unit,
    onTestPing: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (isRunning) 1.12f else 1.03f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600),
            repeatMode = RepeatMode.Reverse
        ),
        label = "scale"
    )
        val primaryGlow by animateColorAsState(
        targetValue = if (isRunning) ConnectedGreen else AccentIndigo,
        animationSpec = tween(450),
        label = "primaryGlow"
    )

    val secondaryGlow by animateColorAsState(
        targetValue = if (isRunning) Color(0xFF34D399) else ProxymaTheme.colors.accentCyan,
        animationSpec = tween(450),
        label = "secondaryGlow"
    )

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier.size(184.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(172.dp)
                    .scale(pulseScale)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                primaryGlow.copy(alpha = if (isRunning) 0.32f else 0.18f),
                                Color.Transparent
                            )
                        )
                    )
            )

            Surface(
                modifier = Modifier.size(148.dp),
                shape = CircleShape,
                color = Color.Transparent,
                border = BorderStroke(
                    width = 1.5.dp,
                    brush = Brush.linearGradient(
                        listOf(
                            secondaryGlow.copy(alpha = 0.65f),
                            primaryGlow.copy(alpha = 0.25f)
                        )
                    )
                )
            ) {}

            Box(
                modifier = Modifier
                    .size(128.dp)
                    .clip(CircleShape)
                    .background(
                        if (isRunning) {
                            Brush.linearGradient(
                                listOf(Color(0xFF059669), ConnectedGreen, Color(0xFF34D399))
                            )
                        } else {
                            Brush.linearGradient(
                                listOf(ProxymaTheme.colors.cardSurface, ProxymaTheme.colors.bgTop)
                            )
                        }
                    )
                    .clickable { onToggle() },
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    shape = CircleShape,
                    color = Color.Transparent,
                    border = BorderStroke(
                        width = 2.dp,
                        color = if (isRunning) Color.White.copy(alpha = 0.35f) else secondaryGlow.copy(alpha = 0.5f)
                    )
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                color = Color.White,
                                modifier = Modifier.size(44.dp),
                                strokeWidth = 3.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.PowerSettingsNew,
                                contentDescription = if (isRunning) "Отключить VPN" else "Подключить VPN",
                                tint = if (isRunning) Color.White else ProxymaTheme.colors.accentCyan,
                                modifier = Modifier.size(54.dp)
                            )
                        }
                    }
                }
            }
        }
                Spacer(modifier = Modifier.height(12.dp))

        Surface(
            shape = CircleShape,
            color = if (isRunning) ConnectedGreen.copy(alpha = 0.14f) else ProxymaTheme.colors.cardSurface,
            border = BorderStroke(
                1.dp,
                if (isRunning) ConnectedGreen.copy(alpha = 0.45f) else ProxymaTheme.colors.cardBorder
            ),
            modifier = Modifier
                .clip(CircleShape)
                .clickable { if (isRunning) onTestPing() }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (isRunning) ConnectedGreen else ProxymaTheme.colors.textSecondary)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isRunning) "Подключено" else "Отключено",
                    color = if (isRunning) ConnectedGreen else ProxymaTheme.colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.4.sp
                )
            }
        }
    }
}
        
    Spacer(modifier = Modifier.height(6.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable { if (isRunning) onTestPing() }
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            if (isRunning) {
                Icon(
                    imageVector = Icons.Rounded.Bolt,
                    contentDescription = null,
                    tint = Color(0xFFFBBF24),
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
            }
            Text(
                text = statusText,
                color = ProxymaTheme.colors.textSecondary,
                fontSize = 12.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun ServerLocationCard(
    name: String,
    protocol: String,
    delayMillis: Long,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val pingColor = when {
        delayMillis in 1..150 -> ConnectedGreen
        delayMillis in 151..350 -> Color(0xFFFBBF24)
        delayMillis > 350 -> Color(0xFFF87171)
        else -> ProxymaTheme.colors.textSecondary
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        color = if (isSelected) {
            ProxymaTheme.colors.accentCyan.copy(alpha = 0.10f)
        } else {
            ProxymaTheme.colors.cardSurface.copy(alpha = 0.75f)
        },
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) ProxymaTheme.colors.accentCyan else ProxymaTheme.colors.cardBorder
        )
    ) {
                Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    color = ProxymaTheme.colors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = protocol.uppercase(),
                        color = ProxymaTheme.colors.accentCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (delayMillis > 0) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "• ${delayMillis} мс",
                            color = pingColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    } else if (delayMillis < 0) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "• недоступен",
                            color = Color(0xFFF87171),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            if (isSelected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Выбрано",
                    tint = ProxymaTheme.colors.accentCyan,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

@Composable
private fun KeyInputDialog(
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onScanQr: () -> Unit,
    onActivate: (String) -> Unit
) {
    var keyText by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ProxymaTheme.colors.cardSurface,
        title = {
            Text(
                "Добавить ключ или подписку",
                color = ProxymaTheme.colors.textPrimary,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column {
                OutlinedButton(
                    onClick = {
                        try {
                            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(TELEGRAM_BOT_DEEP_LINK))
                            context.startActivity(intent)
                        } catch (_: Exception) {
                            Utils.openUri(context, FULL_TELEGRAM_BOT_URL)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, ProxymaTheme.colors.accentCyan)
                ) {
                    Text("✈ Войти через Telegram", color = ProxymaTheme.colors.accentCyan, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    "Или вставьте ключ (UUID), ссылку (https://...) или QR-код:",
                    color = ProxymaTheme.colors.textSecondary,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = keyText,
                    onValueChange = { keyText = it },
                    singleLine = true,
                    placeholder = {
                        Text("UUID или https://...", color = ProxymaTheme.colors.textSecondary, fontSize = 12.sp)
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = ProxymaTheme.colors.textPrimary,
                        unfocusedTextColor = ProxymaTheme.colors.textPrimary,
                        focusedBorderColor = ProxymaTheme.colors.accentCyan,
                        unfocusedBorderColor = ProxymaTheme.colors.cardBorder
                    )
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = { clipboard.getText()?.text?.let { keyText = it.trim() } },
                        contentPadding = PaddingValues(horizontal = 4.dp)
                    ) {
                        Text("Из буфера", color = ProxymaTheme.colors.accentCyan, fontSize = 12.sp)
                    }
                    TextButton(
                        onClick = onScanQr,
                        contentPadding = PaddingValues(horizontal = 4.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painter = painterResource(R.drawable.ic_scan_24dp),
                                contentDescription = "Сканировать QR",
                                tint = ProxymaTheme.colors.accentCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Сканировать QR", color = ProxymaTheme.colors.accentCyan, fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onActivate(keyText) },
                enabled = !isLoading && keyText.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = AccentIndigo)
            ) {
                Text("Добавить", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена", color = ProxymaTheme.colors.textSecondary)
            }
        }
    )
}

@Composable
private fun VpnDisclosureDialog(
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onOpenPrivacy: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDecline,
        containerColor = ProxymaTheme.colors.cardSurface,
        title = {
            Text(
                text = "VPN-подключение и ваши данные",
                color = ProxymaTheme.colors.textPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        },
        text = {
            Column {
                Text(
                    text = "Proxyma Connect использует системный интерфейс Android VpnService для создания зашифрованного туннеля и защиты вашего интернет-трафика.",
                    color = ProxymaTheme.colors.textPrimary,
                    fontSize = 13.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "• Для авторизации ключа и привязки устройства на сервер передаются идентификатор устройства (Android ID), модель и версия ОС.\n• Мы не ведем журналы вашей сетевой активности и не передаем данные третьим лицам.",
                    color = ProxymaTheme.colors.textSecondary,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(
                    onClick = onOpenPrivacy,
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text(
                        text = "Открыть Политику конфиденциальности",
                        color = ProxymaTheme.colors.accentCyan,
                        fontSize = 12.sp
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onAccept,
                colors = ButtonDefaults.buttonColors(containerColor = AccentIndigo)
            ) {
                Text("Согласен", color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDecline) {
                Text("Отказаться", color = ProxymaTheme.colors.textSecondary)
            }
        }
    )
}
