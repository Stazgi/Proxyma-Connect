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
import androidx.compose.material.icons.rounded.Shield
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
private const val TELEGRAM_BOT_URL = "https://t.me"
private const val PRIVACY_POLICY_URL = "https://github.com"

private val AccentIndigo = Color(0xFF6366F1)
private val ConnectedGreen = Color(0xFF10B981)
private fun fetchSubscription(
    url: String,
    deviceHwid: String,
    deviceModel: String,
    osVersion: String
): String {
    val connection = URL(url).openConnection() as java.net.HttpURLConnection
    try {
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        val ua = if (url.contains("proxymavpn")) "v2rayNG/1.9.0" else "Happ/2.0.0"
        connection.setRequestProperty("User-Agent", ua)
        connection.setRequestProperty("Accept-Encoding", "gzip")
        connection.setRequestProperty("X-HWID", deviceHwid)
        connection.setRequestProperty("X-Device-Model", deviceModel)
        connection.setRequestProperty("X-Device-OS", "Android")
        connection.setRequestProperty("X-Ver-OS", osVersion)

        val inputStream = connection.inputStream
        val contentEncoding = connection.contentEncoding
        val userInfoHeader = connection.getHeaderField("Subscription-Userinfo").orEmpty()

        val stream = if ("gzip".equals(contentEncoding, ignoreCase = true)) {
            java.util.zip.GZIPInputStream(inputStream)
        } else {
            inputStream
        }
        val rawBody = stream.bufferedReader().use { it.readText() }.trim()

        if (userInfoHeader.isNotEmpty() && url.contains("proxymavpn")) {
            val infoMap = userInfoHeader.split(";")
                .mapNotNull { part ->
                    val kv = part.trim().split("=")
                    if (kv.size == 2) kv[0].lowercase() to (kv[1].toLongOrNull() ?: 0L) else null
                }.toMap()
            val usedBytes = (infoMap["upload"] ?: 0L) + (infoMap["download"] ?: 0L)
            val totalBytes = infoMap["total"] ?: 0L
            val expireSec = infoMap["expire"] ?: 0L

            val gbDiv = 1024.0 * 1024.0 * 1024.0
            val trafficText = if (totalBytes > 0L) {
                val leftGb = (totalBytes - usedBytes).coerceAtLeast(0L) / gbDiv
                val totalGb = totalBytes / gbDiv
                String.format(Locale.US, "Остаток: %.2f из %.2f ГБ", leftGb, totalGb)
            } else {
                val usedGb = usedBytes / gbDiv
                String.format(Locale.US, "Использовано: %.2f ГБ • Безлимит", usedGb)
            }

            val dateText = if (expireSec > 0L) {
                val sdf = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
                " • До ${sdf.format(Date(expireSec * 1000L))}"
            } else {
                " • Сброс раз в 30 дн."
            }
            MmkvManager.encodeSettings("proxyma_sub_info", "$trafficText$dateText")
        }

        return if (rawBody.contains("://") || rawBody.startsWith("{") || rawBody.startsWith("[")) {
            rawBody
        } else {
            val cleanBase64 = rawBody.replace("\\s".toRegex(), "")
            try {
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
        val allServersState = if (activeGroup != null) {
        mainViewModel.serversForGroup(activeGroup.id).collectAsStateWithLifecycle()
    } else {
        remember { mutableStateOf(emptyList()) }
    }
    val allServers = allServersState.value
    val isRunning = uiState.isRunning
    val selectedGuid = uiState.selectedGuid
    val statusText = mainViewModel.formatStatus(uiState.status)

    LaunchedEffect(allServers, selectedGuid) {
        if (allServers.isNotEmpty() && (selectedGuid.isNullOrEmpty() || allServers.none { it.guid == selectedGuid })) {
            onAction(MainAction.SelectServer(allServers.first().guid))
        }
    }

    val scope = rememberCoroutineScope()
    val context = LocalContext.current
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

        val targetGroupId = activeGroup?.id ?: uiState.selectedGroupId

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

                val isExternalUrl = cleanKey.startsWith("http://", ignoreCase = true) ||
                    cleanKey.startsWith("https://", ignoreCase = true) ||
                    (cleanKey.contains(".") && cleanKey.contains("/"))
                                    val (decodedText, importGroupId) = when {
                    isDirectLink -> Pair(cleanKey, targetGroupId)
                    isExternalUrl -> {
                        val fullUrl = if (cleanKey.startsWith("http", ignoreCase = true)) cleanKey else "https://$cleanKey"
                        if (fullUrl.contains("proxymavpn")) {
                            MmkvManager.encodeSettings("proxyma_last_key", fullUrl)
                        }
                        val existingSub = MmkvManager.decodeSubscriptions().find { it.subscription.url == fullUrl }
                        val subIdForUrl = if (existingSub != null) {
                            existingSub.guid
                        } else {
                            val newId = Utils.getUuid()
                            val subItem = SubscriptionItem(
                                remarks = android.net.Uri.parse(fullUrl).host ?: "Подписка",
                                url = fullUrl
                            )
                            MmkvManager.encodeSubscription(newId, subItem)
                            newId
                        }
                        Pair(fetchSubscription(fullUrl, deviceHwid, deviceModel, osVersion), subIdForUrl)
                    }
                    else -> {
                        MmkvManager.encodeSettings("proxyma_last_key", cleanKey)
                        val subId = cleanKey.take(16)
                        val text = if (subId == cleanKey) {
                            fetchSubscription("$PROXYMA_SUB_BASE_URL$cleanKey", deviceHwid, deviceModel, osVersion)
                        } else {
                            try {
                                fetchSubscription("$PROXYMA_SUB_BASE_URL$subId", deviceHwid, deviceModel, osVersion)
                            } catch (_: Exception) {
                                fetchSubscription("$PROXYMA_SUB_BASE_URL$cleanKey", deviceHwid, deviceModel, osVersion)
                            }
                        }
                        Pair(text, targetGroupId)
                    }
                }

var finalGroupId = importGroupId
if (finalGroupId.isEmpty()) {
    val existingDefault = MmkvManager.decodeSubscriptions().firstOrNull()
    finalGroupId = if (existingDefault != null) {
        existingDefault.guid
    } else {
        val newId = Utils.getUuid()
        MmkvManager.encodeSubscription(
            newId,
            SubscriptionItem(remarks = "Конфигурация Proxyma", url = "")
        )
        newId
    }
}

                val trimmedDecoded = decodedText.trim()
                var totalImported = 0

                if (trimmedDecoded.startsWith("[")) {
                    val arr = org.json.JSONArray(trimmedDecoded)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val (c, _) = AngConfigManager.importBatchConfig(
                            server = obj.toString(),
                            subid = finalGroupId,
                            append = (i > 0) || !isExternalUrl
                        )
                        totalImported += c
                    }
                } else if (trimmedDecoded.startsWith("{")) {
                    val (c, _) = AngConfigManager.importBatchConfig(
                        server = trimmedDecoded,
                        subid = finalGroupId,
                        append = !isExternalUrl
                    )
                    totalImported += c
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
                            append = !isExternalUrl
                        )
                        totalImported += c
                    }
                }

                if (totalImported > 0) {
                    withContext(Dispatchers.Main) {
                        onAction(MainAction.RefreshGroups)
                        onAction(MainAction.SelectGroup(finalGroupId))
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
            onDecline = {
                showVpnDisclosure = false
            },
            onOpenPrivacy = {
                Utils.openUri(context, PRIVACY_POLICY_URL)
            }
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
                        Text(
                            text = "P",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Proxyma Connect",
                            color = ProxymaTheme.colors.textPrimary,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Защищённый туннель",
                            color = ProxymaTheme.colors.accentCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Row {
                    IconButton(onClick = { showKeyDialog = true }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_add_24dp),
                            contentDescription = "Ключ доступа",
                            tint = ProxymaTheme.colors.textPrimary
                        )
                    }
                    IconButton(onClick = { onNavigate(MainDestination.Settings) }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_settings_24dp),
                            contentDescription = "Настройки",
                            tint = ProxymaTheme.colors.textPrimary
                        )
                    }
                }
            }
                        Spacer(modifier = Modifier.height(16.dp))

                if (groups.isEmpty() && !isLoading) {
                EmptyActivationCard(
                    onScanQr = { launchQrScanner() },
                    onActivate = { uuid -> activateKey(uuid) }
                )
            } else {
                SubscriptionStatusCard(
                    groupRemarks = activeGroup?.remarks,
                    isLoading = isLoading,
                    onRefresh = {
                        val savedKey = MmkvManager.decodeSettingsString("proxyma_last_key").orEmpty()
                        if (savedKey.isNotEmpty()) {
                            activateKey(savedKey)
                        } else {
                            showKeyDialog = true
                        }
                    },
                    onDeleteSub = {
                        MmkvManager.encodeSettings("proxyma_last_key", "")
                        scope.launch(Dispatchers.IO) {
                            MmkvManager.decodeSubscriptions().forEach { cache ->
                                SettingsManager.removeSubscriptionWithDefault(cache.guid)
                            }
                            withContext(Dispatchers.Main) {
                                onAction(MainAction.RemoveAllServers)
                                onAction(MainAction.RefreshGroups)
                            }
                        }
                    }
                )

                Spacer(modifier = Modifier.height(20.dp))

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

                Spacer(modifier = Modifier.height(20.dp))

                val expandedGroups = remember { mutableStateMapOf<String, Boolean>() }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Подписки и локации (${allServers.size})",
                        color = ProxymaTheme.colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    TextButton(
                        onClick = { onAction(MainAction.TestRealAllServers) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text(
                            text = "⚡ Проверить пинг",
                            color = ProxymaTheme.colors.accentCyan,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (groups.isEmpty() && allServers.isEmpty() && !isLoading) {
                        items(groups, key = { it.id }) { group ->
                            val groupServers by mainViewModel.serversForGroup(group.id).collectAsStateWithLifecycle()
                            val isExpanded = expandedGroups[group.id] ?: (group.id == activeGroup?.id)
                            val title = if (group.remarks.isBlank() || group.remarks.equals("Default", ignoreCase = true)) {
                                "Конфигурация Proxyma"
                            } else {
                                group.remarks
                            }

                            Surface(
                                color = ProxymaTheme.colors.cardSurface,
                                border = BorderStroke(1.dp, ProxymaTheme.colors.cardBorder),
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { expandedGroups[group.id] = !isExpanded },
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                imageVector = if (isExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                                                contentDescription = null,
                                                tint = ProxymaTheme.colors.accentCyan
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Column {
                                                Text(
                                                    text = title,
                                                    color = ProxymaTheme.colors.textPrimary,
                                                    fontSize = 15.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "Локаций: ${groupServers.size}",
                                                    color = ProxymaTheme.colors.textSecondary,
                                                    fontSize = 12.sp
                                                )
                                            }
                                        }

                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            IconButton(
                                                onClick = { onAction(MainAction.UpdateGroupSubscription(group.id)) },
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Refresh,
                                                    contentDescription = "Обновить",
                                                    tint = ProxymaTheme.colors.accentCyan,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            if (groups.size > 1) {
                                                IconButton(
                                                    onClick = {
                                                        scope.launch(Dispatchers.IO) {
                                                            SettingsManager.removeSubscriptionWithDefault(group.id)
                                                            withContext(Dispatchers.Main) {
                                                                onAction(MainAction.RefreshGroups)
                                                            }
                                                        }
                                                    },
                                                    modifier = Modifier.size(34.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Close,
                                                        contentDescription = "Удалить",
                                                        tint = Color(0xFFEF4444),
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (isExpanded) {
                                        Spacer(modifier = Modifier.height(10.dp))
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            groupServers.forEach { server ->
                                                val isSelected = server.guid == selectedGuid
                                                ServerLocationCard(
                                                    name = server.profile.remarks.ifBlank { "Сервер Proxyma" },
                                                    protocol = server.profile.configType.name,
                                                    delayMillis = server.testDelayMillis,
                                                    isSelected = isSelected,
                                                    onClick = { onAction(MainAction.SelectServer(server.guid)) }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        items(allServers, key = { it.guid }) { server ->
                            val isSelected = server.guid == selectedGuid
                            ServerLocationCard(
                                name = server.profile.remarks.ifBlank { "Сервер Proxyma" },
                                protocol = server.profile.configType.name,
                                delayMillis = server.testDelayMillis,
                                isSelected = isSelected,
                                onClick = { onAction(MainAction.SelectServer(server.guid)) }
                            )
                        }
                    }
                }
            }
        }
    }
}
@Composable
private fun SubscriptionStatusCard(
    groupRemarks: String?,
    isLoading: Boolean,
    onRefresh: () -> Unit,
    onDeleteSub: () -> Unit
) {
    val title = if (groupRemarks.isNullOrBlank() || groupRemarks.equals("Default", ignoreCase = true)) {
        "Конфигурация Proxyma"
    } else {
        groupRemarks
    }

    val subInfo = MmkvManager.decodeSettingsString("proxyma_sub_info")
        .orEmpty()
        .ifBlank { "Ключ активен • Нажмите обновить для проверки" }

    val progressFraction = remember(subInfo) {
        val match = Regex("""([0-9]+(?:\.[0-9]+)?)\s*из\s*([0-9]+(?:\.[0-9]+)?)""").find(subInfo)
        if (match != null) {
            val left = match.groupValues[1].toFloatOrNull() ?: 0f
            val total = match.groupValues[2].toFloatOrNull() ?: 0f
            if (total > 0f) (left / total).coerceIn(0f, 1f) else null
        } else {
            null
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = ProxymaTheme.colors.cardSurface,
        border = BorderStroke(1.dp, ProxymaTheme.colors.cardBorder)
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(ProxymaTheme.colors.accentCyan.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = ProxymaTheme.colors.accentCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            color = ProxymaTheme.colors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = subInfo,
                            color = ProxymaTheme.colors.textSecondary,
                            fontSize = 12.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                
                Spacer(modifier = Modifier.width(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable(enabled = !isLoading) { onRefresh() },
                        shape = CircleShape,
                        color = ProxymaTheme.colors.bgTop.copy(alpha = 0.7f),
                        border = BorderStroke(1.dp, ProxymaTheme.colors.cardBorder)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = ProxymaTheme.colors.accentCyan,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Обновить подписку",
                                    tint = ProxymaTheme.colors.accentCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    Surface(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable { onDeleteSub() },
                        shape = CircleShape,
                        color = Color(0xFFEF4444).copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.3f))
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Выйти",
                                tint = Color(0xFFEF4444),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            if (progressFraction != null) {
                Spacer(modifier = Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(ProxymaTheme.colors.bgTop)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progressFraction)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(
                                Brush.horizontalGradient(
                                    listOf(ProxymaTheme.colors.accentCyan, ConnectedGreen)
                                )
                            )
                    )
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
                Text(text = "🔑", fontSize = 36.sp)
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
                            Utils.openUri(context, TELEGRAM_BOT_URL)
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
                    onClick = { Utils.openUri(context, PRIVACY_POLICY_URL) }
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

        Spacer(modifier = Modifier.height(10.dp))

        Surface(
            shape = CircleShape,
            color = if (isRunning) ConnectedGreen.copy(alpha = 0.14f) else ProxymaTheme.colors.cardSurface,
            border = BorderStroke(
                1.dp,
                if (isRunning) ConnectedGreen.copy(alpha = 0.45f) else ProxymaTheme.colors.cardBorder
            )
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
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
                    text = if (isRunning) "ЗАЩИТА ВКЛЮЧЕНА" else "ГОТОВО К ПОДКЛЮЧЕНИЮ",
                    color = if (isRunning) ConnectedGreen else ProxymaTheme.colors.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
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
            .clip(RoundedCornerShape(18.dp))
            .clickable { onClick() },
        shape = RoundedCornerShape(18.dp),
        color = if (isSelected) {
            ProxymaTheme.colors.accentCyan.copy(alpha = 0.08f)
        } else {
            ProxymaTheme.colors.cardSurface.copy(alpha = 0.75f)
        },
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) ProxymaTheme.colors.accentCyan else ProxymaTheme.colors.cardBorder
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    color = ProxymaTheme.colors.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = ProxymaTheme.colors.bgTop.copy(alpha = 0.85f),
                        border = BorderStroke(1.dp, ProxymaTheme.colors.cardBorder)
                    ) {
                        Text(
                            text = protocol.uppercase(),
                            color = ProxymaTheme.colors.accentCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    if (delayMillis > 0) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "• ${delayMillis} мс",
                            color = pingColor,
                            fontSize = 12.sp,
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
                    modifier = Modifier.size(22.dp)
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
                Text(
                    "Вставьте ключ (UUID), ссылку на подписку (https://...) или отсканируйте QR-код:",
                    color = ProxymaTheme.colors.textSecondary,
                    fontSize = 13.sp
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = keyText,
                    onValueChange = { keyText = it },
                    singleLine = true,
                    placeholder = {
                        Text(
                            "UUID или https://...",
                            color = ProxymaTheme.colors.textSecondary,
                            fontSize = 12.sp
                        )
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
