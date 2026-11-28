package com.starlr.app.ui.screens.login

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.starlr.app.AppContainer
import com.starlr.app.R
import com.starlr.app.TurnstileActivity
import com.starlr.app.TurnstilePage
import com.starlr.app.data.StarlrRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class AuthUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val message: String? = null,
    /** 站点 Turnstile sitekey；null = 未启用（本地 dev / 旧后端），直接调登录接口 */
    val siteKey: String? = null,
    val configLoaded: Boolean = false,
    /** 是否展示「网页登录（SSO）」兜底入口 */
    val fallbackAvailable: Boolean = false,
)

/** 等待人机验证结果期间暂存的凭据（只存在内存里，不经过 Intent/磁盘） */
private data class PendingAuth(
    val mode: String,
    val identifier: String,
    val password: String,
    val email: String? = null,
    val nickname: String? = null,
)

private fun openAuthBrowser(context: android.content.Context, url: String) {
    try {
        val tabsIntent = androidx.browser.customtabs.CustomTabsIntent.Builder()
            .setDefaultColorSchemeParams(
                androidx.browser.customtabs.CustomTabColorSchemeParams.Builder()
                    .setToolbarColor(android.graphics.Color.parseColor("#090C1F"))
                    .build(),
            )
            .build()
        tabsIntent.intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        tabsIntent.launchUrl(context, android.net.Uri.parse(url))
    } catch (e: Exception) {
        context.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

/** 登录 / 注册 共用 VM（两个屏共用一个实例会出现状态串扰，这里每屏独立创建） */
class AuthViewModel(private val container: AppContainer) : ViewModel() {

    private val repo = container.repository

    private val _state = MutableStateFlow(AuthUiState())
    val state: StateFlow<AuthUiState> = _state

    init {
        refreshSiteConfig()
    }

    /** 拉取站点配置：决定是否需要内嵌人机验证 */
    fun refreshSiteConfig() {
        viewModelScope.launch {
            val cfg = runCatching { repo.api.siteConfig() }.getOrNull()
            _state.value = _state.value.copy(
                siteKey = cfg?.turnstileSiteKey,
                configLoaded = true,
                fallbackAvailable = cfg?.turnstileSiteKey != null || _state.value.fallbackAvailable,
            )
        }
    }

    fun login(identifier: String, password: String) = runAuth {
        repo.login(identifier.trim(), password, null)
    }

    fun loginWithToken(identifier: String, password: String, token: String) = runAuth {
        repo.login(identifier.trim(), password, token)
    }

    fun register(username: String, email: String, password: String, nickname: String?) = runAuth {
        repo.register(username, email, password, nickname, null)
    }

    fun registerWithToken(
        username: String,
        email: String,
        password: String,
        nickname: String?,
        token: String,
    ) = runAuth {
        repo.register(username, email, password, nickname, token)
    }

    /** 等待 Turnstile 结果期间暂存凭据：放 VM（内存）里，屏幕旋转不会丢，也不会写 saved state */
    private var pendingAuth: PendingAuth? = null

    fun beginTurnstile(
        mode: String,
        identifier: String,
        password: String,
        email: String,
        nickname: String?,
    ) {
        pendingAuth = PendingAuth(mode, identifier, password, email, nickname)
    }

    fun completeTurnstile(ok: Boolean, token: String?, errorMessage: String?) {
        val p = pendingAuth
        pendingAuth = null
        if (p == null) return
        if (!ok) {
            // 用户主动取消不报错；加载/域名/网络失败时把原因带回登录页
            if (!errorMessage.isNullOrBlank()) reportTurnstileError(errorMessage)
            return
        }
        if (!TurnstilePage.isValidToken(token)) {
            reportTurnstileError("人机验证未返回有效结果，请重试")
            return
        }
        if (p.mode == "login") {
            loginWithToken(p.identifier, p.password, token!!)
        } else {
            registerWithToken(p.identifier, p.email.orEmpty(), p.password, p.nickname, token!!)
        }
    }

    fun reportTurnstileError(message: String) {
        _state.value = _state.value.copy(loading = false, error = message, fallbackAvailable = true)
    }

    fun clearError() {
        if (_state.value.error != null) _state.value = _state.value.copy(error = null)
    }

    private fun runAuth(block: suspend () -> Unit) {
        if (_state.value.loading) return
        _state.value = _state.value.copy(loading = true, error = null, message = null)
        viewModelScope.launch {
            try {
                block()
                _state.value = _state.value.copy(loading = false)
            } catch (e: Exception) {
                val err = StarlrRepository.toApiError(e)
                val needsTurnstile = err.code == "TURNSTILE_FAILED" || err.code == "TURNSTILE_REQUIRED"
                _state.value = _state.value.copy(
                    loading = false,
                    error = if (needsTurnstile) "人机校验失败，请重试或改用网页登录" else err.message,
                    fallbackAvailable = needsTurnstile || _state.value.fallbackAvailable,
                )
                // 配置没拉到（网络抖动/旧缓存）导致没走内嵌验证时，补拉一次，下次点击就会带上 token
                if (needsTurnstile && _state.value.siteKey == null) refreshSiteConfig()
            }
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = AuthViewModel(container) as T
    }
}

/**
 * 登录页 —— 品牌头部 + 用户名/邮箱 + 密码。
 */
@Composable
fun LoginScreen(
    container: AppContainer,
    onDone: () -> Unit,
) {
    val vm: AuthViewModel = viewModel(factory = AuthViewModel.Factory(container))
    val state by vm.state.collectAsState()
    val session by container.repository.session.collectAsState()
    val context = LocalContext.current
    val repo = container.repository

    var mode by rememberSaveable { mutableStateOf("login") } // login | register
    var identifier by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var nickname by rememberSaveable { mutableStateOf("") }
    // 密码只留在内存：rememberSaveable 会写进 saved state Bundle（进程被回收时落盘），不适合存密码
    var password by remember { mutableStateOf("") }

    // 内嵌人机验证：凭据暂存在 VM（内存），拿到 Turnstile token 后再调登录/注册接口
    val turnstileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        vm.completeTurnstile(
            ok = result.resultCode == Activity.RESULT_OK,
            token = result.data?.getStringExtra(TurnstileActivity.EXTRA_TOKEN),
            errorMessage = result.data?.getStringExtra(TurnstileActivity.EXTRA_ERROR),
        )
    }

    val startTurnstile = {
        val siteKey = state.siteKey
        if (siteKey == null) {
            // 站点未启用 Turnstile（本地 dev / 旧后端）：直接登录；若服务端仍要求验证会返回
            // TURNSTILE_FAILED，此时页面会露出「网页登录」兜底并补拉配置
            if (mode == "login") vm.login(identifier, password)
            else vm.register(identifier, email, password, nickname)
        } else {
            vm.beginTurnstile(
                mode = mode,
                identifier = identifier,
                password = password,
                email = email,
                nickname = nickname.ifBlank { null },
            )
            turnstileLauncher.launch(TurnstileActivity.intent(context, siteKey, repo.serverOrigin))
        }
    }

    // 登录成功 → 关闭登录页
    androidx.compose.runtime.LaunchedEffect(session.loggedIn) {
        if (session.loggedIn) onDone()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(84.dp))
        // 品牌区（注意：不能用 R.mipmap.ic_launcher——API 26+ 解析为 adaptive icon XML，
        // painterResource 只支持矢量/位图，会抛 IllegalArgumentException 闪退，故用 drawable-nodpi 位图）
        Image(
            painter = painterResource(R.drawable.login_logo),
            contentDescription = null,
            modifier = Modifier.size(72.dp).clip(RoundedCornerShape(18.dp)),
        )
        Spacer(Modifier.height(10.dp))
        Text("Starlr", fontSize = 32.sp, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(44.dp))

        if (mode == "register") {
            OutlinedTextField(
                value = identifier,
                onValueChange = { identifier = it },
                label = { Text("用户名（3-20 位字母数字）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = MaterialTheme.colorScheme.primary, cursorColor = MaterialTheme.colorScheme.primary),
            )
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = nickname,
                onValueChange = { nickname = it },
                label = { Text("昵称（可选）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = MaterialTheme.colorScheme.primary, cursorColor = MaterialTheme.colorScheme.primary),
            )
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text("邮箱") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = MaterialTheme.colorScheme.primary, cursorColor = MaterialTheme.colorScheme.primary),
            )
            Spacer(Modifier.height(14.dp))
        } else {
            OutlinedTextField(
                value = identifier,
                onValueChange = { identifier = it },
                label = { Text("用户名或邮箱") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = MaterialTheme.colorScheme.primary, cursorColor = MaterialTheme.colorScheme.primary),
            )
            Spacer(Modifier.height(14.dp))
        }
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("密码（8 位以上）") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = MaterialTheme.colorScheme.primary, cursorColor = MaterialTheme.colorScheme.primary),
        )

        state.error?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
        }
        state.message?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        }

        Spacer(Modifier.height(24.dp))
        Button(
            onClick = { startTurnstile() },
            enabled = !state.loading && identifier.isNotBlank() && password.isNotBlank() &&
                (mode == "login" || (email.isNotBlank() && password.length >= 8)),
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
        ) {
            if (state.loading) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
            } else {
                Text(if (mode == "login") "登录" else "注册", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(
            buildAnnotatedString {
                append(if (mode == "login") "登录即代表你同意 " else "注册即表示你同意 ")
                withLink(
                    LinkAnnotation.Url(com.starlr.app.data.StarlrRepository.appAuthUrl(container.repository.serverConfig.current).removeSuffix("/app-auth") + "/terms", TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)))
                ) { append("《用户协议》") }
                append(" 和 ")
                withLink(
                    LinkAnnotation.Url(com.starlr.app.data.StarlrRepository.appAuthUrl(container.repository.serverConfig.current).removeSuffix("/app-auth") + "/privacy", TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)))
                ) { append("《隐私政策》") }
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(14.dp))
        TextButton(onClick = {
            mode = if (mode == "login") "register" else "login"
            vm.clearError()
        }) {
            Text(
                if (mode == "login") "还没有账号？注册一个" else "已有账号？去登录",
                color = MaterialTheme.colorScheme.primary,
                fontSize = 14.sp,
            )
        }
        // 内嵌验证不可用时的兜底：真实浏览器完成网页登录（Turnstile 由站点页面处理），
        // 登录后由 starlr://auth 深链回传一次性 ticket（MainActivity 兑换）。
        if (state.fallbackAvailable) {
            TextButton(onClick = {
                vm.clearError()
                val url = repo.appAuthUrl + if (mode == "register") "?mode=register" else "?mode=login"
                openAuthBrowser(context, url)
            }) {
                Text(
                    "遇到验证问题？改用网页登录（SSO）",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                )
            }
        }
        Spacer(Modifier.height(40.dp))
    }
}
