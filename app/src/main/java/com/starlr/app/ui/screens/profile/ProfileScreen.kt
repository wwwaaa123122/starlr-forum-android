package com.starlr.app.ui.screens.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.starlr.app.AppContainer
import com.starlr.app.data.Post
import com.starlr.app.data.ProfileCache
import com.starlr.app.data.ProfileDiskCache
import com.starlr.app.data.Reply
import com.starlr.app.data.StarlrRepository
import com.starlr.app.data.User
import com.starlr.app.ui.components.Avatar
import com.starlr.app.ui.components.EmptyGlyph
import com.starlr.app.ui.components.PostCard
import com.starlr.app.ui.components.joinedMonth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

data class ProfileState(
    val loading: Boolean = false,
    val user: User? = null,
    val posts: List<Post> = emptyList(),
    val replies: List<Reply> = emptyList(),
    val likes: List<Post> = emptyList(),
    val postPage: Int = 1,
    val replyPage: Int = 1,
    val likePage: Int = 1,
    val postHasMore: Boolean = false,
    val replyHasMore: Boolean = false,
    val likeHasMore: Boolean = false,
    val error: String? = null,
)

/** 用户资料 VM：资料 + 帖子/回复 Tab 分页 */
class ProfileViewModel(private val repo: StarlrRepository) : ViewModel() {

    private val _state = MutableStateFlow(ProfileState())
    val state: StateFlow<ProfileState> = _state

    private var target: String? = null
    private var loadedFor: String? = null

    /** 进入页面：绑定目标用户并刷新第一页（命中缓存时先回显，再静默刷新） */
    fun bind(username: String?) {
        target = username
        val name = username ?: repo.session.value.user?.username
        if (name != null && _state.value.user == null) {
            // 1) 进程内内存缓存（最快）；2) 持久化缓存（重启后第一次进页也秒开）
            val hit = ProfileCache.get(repo.serverConfig.current, name, repo.session.value.user?.username)
                ?.let { ProfileDiskCache.Snapshot(it.user, it.posts, it.replies, it.likes, it.postHasMore, it.replyHasMore, it.likeHasMore) }
                ?: ProfileDiskCache.get(repo.appContext, repo, name)
            if (hit != null) {
                _state.value = _state.value.copy(
                    user = hit.user,
                    posts = hit.posts,
                    replies = hit.replies,
                    likes = hit.likes,
                    postPage = 1,
                    replyPage = 1,
                    likePage = 1,
                    postHasMore = hit.postHasMore,
                    replyHasMore = hit.replyHasMore,
                    likeHasMore = hit.likeHasMore,
                    loading = false,
                    error = null,
                )
                loadedFor = name
            }
        }
        refresh()
    }

    fun refresh() {
        val name = target ?: repo.session.value.user?.username ?: return
        if (_state.value.loading) return
        _state.value = _state.value.copy(loading = true, error = null)
        viewModelScope.launch {
            val userResult = runCatching { repo.api.getUser(name).user }
            userResult.fold(
                onSuccess = { user ->
                    loadedFor = name
                    _state.value = _state.value.copy(user = user)
                },
                onFailure = { e ->
                    _state.value = _state.value.copy(
                        loading = false,
                        error = StarlrRepository.toApiError(e).message,
                    )
                    return@launch
                },
            )
            coroutineScope {
                launch {
                    runCatching { repo.api.getUserPosts(name, page = 1, pageSize = 20) }.onSuccess { res ->
                        _state.value = _state.value.copy(
                            posts = res.posts,
                            postPage = 1,
                            postHasMore = res.pagination.hasMore,
                        )
                    }
                }
                launch {
                    runCatching { repo.api.getUserReplies(name, page = 1, pageSize = 20) }.onSuccess { res ->
                        _state.value = _state.value.copy(
                            replies = res.replies,
                            replyPage = 1,
                            replyHasMore = res.pagination.hasMore,
                        )
                    }
                }
                launch {
                    val me = repo.session.value.user
                    val isMe = me?.username == name
                    if (isMe || _state.value.user?.likesPublic == true) {
                        runCatching { repo.api.getUserLikes(name, page = 1, pageSize = 20) }.onSuccess { res ->
                            _state.value = _state.value.copy(
                                likes = res.posts,
                                likePage = 1,
                                likeHasMore = res.pagination.hasMore,
                            )
                        }
                    }
                }
            }
            // 刷新成功：整包写入两级缓存（下次进页/重启后秒开）
            val s = _state.value
            if (s.user != null && s.error == null) {
                ProfileCache.put(
                    server = repo.serverConfig.current,
                    username = name,
                    currentAccount = repo.session.value.user?.username,
                    user = s.user,
                    posts = s.posts,
                    replies = s.replies,
                    likes = s.likes,
                    postHasMore = s.postHasMore,
                    replyHasMore = s.replyHasMore,
                    likeHasMore = s.likeHasMore,
                )
                ProfileDiskCache.put(
                    context = repo.appContext,
                    repo = repo,
                    username = name,
                    user = s.user,
                    posts = s.posts,
                    replies = s.replies,
                    likes = s.likes,
                    postHasMore = s.postHasMore,
                    replyHasMore = s.replyHasMore,
                    likeHasMore = s.likeHasMore,
                )
            }
            _state.value = _state.value.copy(loading = false)
        }
    }

    /** 加载更多（tab: 0=帖子 1=回复） */
    fun loadMore(tab: Int) {
        val name = loadedFor ?: return
        val s = _state.value
        if (s.loading) return
        val isPosts = tab == 0
        val isLikes = tab == 2
        if (isPosts && !s.postHasMore) return
        if (!isPosts && isLikes && !s.likeHasMore) return
        if (!isPosts && !isLikes && !s.replyHasMore) return
        _state.value = s.copy(loading = true)

        viewModelScope.launch {
            try {
                if (isPosts) {
                    val res = repo.api.getUserPosts(name, page = s.postPage + 1, pageSize = 20)
                    val existing = _state.value.posts.map { it.id }.toSet()
                    _state.value = _state.value.copy(
                        posts = _state.value.posts + res.posts.filterNot { it.id in existing },
                        postPage = s.postPage + 1,
                        postHasMore = res.pagination.hasMore,
                        loading = false,
                    )
                } else if (isLikes) {
                    val res = repo.api.getUserLikes(name, page = s.likePage + 1, pageSize = 20)
                    val existing = _state.value.likes.map { it.id }.toSet()
                    _state.value = _state.value.copy(
                        likes = _state.value.likes + res.posts.filterNot { it.id in existing },
                        likePage = s.likePage + 1,
                        likeHasMore = res.pagination.hasMore,
                        loading = false,
                    )
                } else {
                    val res = repo.api.getUserReplies(name, page = s.replyPage + 1, pageSize = 20)
                    val existing = _state.value.replies.map { it.id }.toSet()
                    _state.value = _state.value.copy(
                        replies = _state.value.replies + res.replies.filterNot { it.id in existing },
                        replyPage = s.replyPage + 1,
                        replyHasMore = res.pagination.hasMore,
                        loading = false,
                    )
                }
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    loading = false,
                    error = StarlrRepository.toApiError(e).message,
                )
            }
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = ProfileViewModel(container.repository) as T
    }
}

/**
 * 用户资料页 —— X Profile 形态：
 * 渐变横幅 + 叠压头像 + 统计（帖子/回复）+ 帖子/回复 Tab 列表。
 */
@Composable
fun ProfileScreen(
    container: AppContainer,
    username: String?,
    loggedIn: Boolean,
    onOpenPost: (String) -> Unit,
    onOpenUser: (String) -> Unit,
    onLogin: () -> Unit,
    onSettings: () -> Unit,
    onBookmarks: () -> Unit = {},
    onBack: (() -> Unit)?,
) {
    val vm: ProfileViewModel = viewModel(factory = ProfileViewModel.Factory(container))
    val state by vm.state.collectAsState()
    val session by container.repository.session.collectAsState()
    // tab 状态按 label 字符串持久化，避免 tab 列表变化时索引漂移（如「喜欢」出现/隐藏）
    val tabLabels = listOf("帖子", "回复", "喜欢")
    var tabLabel by rememberSaveable { mutableStateOf("帖子") }
    val tab = tabLabels.indexOf(tabLabel).coerceAtLeast(0)
    // 背景图/头像点击放大：state 必须放在任何提前 return 之前（hooks 顺序）
    var viewerUrl by remember { mutableStateOf<String?>(null) }

    val target = username ?: session.user?.username
    LaunchedEffect(target) { vm.bind(username) }

    // 未登录访问「我」
    if (username == null && !loggedIn) {
        Column(
            Modifier.fillMaxSize().padding(vertical = 96.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            EmptyGlyph("✦")
            Spacer(Modifier.height(12.dp))
            Text("登录后查看你的主页", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            TextButton(onClick = onLogin) { Text("去登录") }
        }
        return
    }

    val user = state.user
    val baseUrl = com.starlr.app.ui.BuildConfigAware.baseUrl
    val backgroundFull = com.starlr.app.ui.components.mediaUrl(user?.backgroundUrl, baseUrl)
    val avatarFull = com.starlr.app.ui.components.avatarUrl(user?.avatarUrl, user?.uid, baseUrl)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        LazyColumn(Modifier.fillMaxSize()) {
            // 沉浸式背景图头部 + 操作按钮
            item {
                Box {
                    com.starlr.app.ui.components.ProfileBanner(
                        backgroundUrl = backgroundFull,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                            .then(
                                if (backgroundFull != null) {
                                    Modifier.clickable { viewerUrl = backgroundFull }
                                } else {
                                    Modifier
                                },
                            ),
                    )
                    // 头像放进背景图内部（底部左侧），不再悬挂到背景图外
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 16.dp, bottom = 12.dp)
                            .size(90.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.background, CircleShape)
                            .padding(3.dp)
                            .then(
                                if (avatarFull != null) {
                                    Modifier.clickable { viewerUrl = avatarFull }
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        Avatar(
                            url = avatarFull,
                            name = user?.username ?: "用",
                            size = 84.dp,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .statusBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        if (onBack != null) {
                            IconButton(
                                onClick = onBack,
                                modifier = Modifier.background(
                                    androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.25f),
                                    CircleShape,
                                ),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = androidx.compose.ui.graphics.Color.White)
                            }
                        }
                    }
                    if (username == null) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .statusBarsPadding()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            IconButton(
                                onClick = onBookmarks,
                                modifier = Modifier.background(
                                    androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.25f),
                                    CircleShape,
                                ),
                            ) {
                                Icon(
                                    Icons.Filled.BookmarkBorder,
                                    contentDescription = "书签",
                                    tint = androidx.compose.ui.graphics.Color.White,
                                )
                            }
                            IconButton(
                                onClick = onSettings,
                                modifier = Modifier.background(
                                    androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.25f),
                                    CircleShape,
                                ),
                            ) {
                                Icon(Icons.Filled.Settings, contentDescription = "设置", tint = androidx.compose.ui.graphics.Color.White)
                            }
                        }
                    }
                }
            }

            // 基本信息（头像已在背景图内部）
            item {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                user?.nickname?.takeIf { it.isNotBlank() } ?: user?.username ?: "",
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Black,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                            Text(
                                "@${user?.username}",
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                        }
                        if (username == null) {
                            OutlinedButton(
                                onClick = onSettings,
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("编辑资料", fontSize = 13.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        buildString {
                            append("UID ${user?.uid ?: "—"}")
                            user?.createdAt?.let { append(" · 加入于 ${joinedMonth(it)}") }
                        },
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        user?.bio?.takeIf { it.isNotBlank() }
                            ?: if (username == null) "还没有填写简介" else "暂无简介",
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = if (user?.bio.isNullOrBlank()) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                    Spacer(Modifier.height(12.dp))
                    // 统计卡片：帖子 / 回复 / 加入，填掉头像下方的空白，同时保留原信息
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ProfileStat("帖子", "${user?.postCount ?: 0}", Modifier.weight(1f))
                        VerticalDivider(Modifier.height(28.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        ProfileStat("回复", "${user?.replyCount ?: 0}", Modifier.weight(1f))
                        VerticalDivider(Modifier.height(28.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        ProfileStat("加入", joinedMonth(user?.createdAt).ifBlank { "—" }, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }

            // Tab
            item {
                TabRow(
                    selectedTabIndex = tab,
                    containerColor = MaterialTheme.colorScheme.background,
                    indicator = { positions ->
                        TabRowDefaults.SecondaryIndicator(
                            Modifier.tabIndicatorOffset(positions[tab]),
                            color = MaterialTheme.colorScheme.primary,
                            height = 3.dp,
                        )
                    },
                ) {
                    val tabs = buildList {
                        add("帖子"); add("回复")
                        val isMe = username == null || session.user?.username == user?.username
                        if (isMe || user?.likesPublic == true) add("喜欢")
                    }
                    tabs.forEachIndexed { i, label ->
                        Tab(
                            selected = tab == i,
                            onClick = { tabLabel = label },
                            text = { Text(label, fontWeight = if (tab == i) FontWeight.Bold else FontWeight.Normal) },
                        )
                    }
                }
            }

            // 帖子 / 回复列表
            if (tab == 0) {
                if (state.loading && state.posts.isEmpty()) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        ) { CircularProgressIndicator() }
                    }
                }
                items(state.posts, key = { "p_${it.id}" }) { post ->
                    PostCard(
                        post = post,
                        baseUrl = com.starlr.app.ui.BuildConfigAware.baseUrl,
                        onOpen = { onOpenPost(post.id) },
                        onLike = null,
                        onFavorite = null,
                        onAuthorClick = { onOpenUser(post.authorName) },
                        showCategory = true,
                    )
                    Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
                }
                if (state.postHasMore) {
                    item {
                        TextButton(onClick = { vm.loadMore(0) }, modifier = Modifier.fillMaxWidth()) { Text("加载更多") }
                    }
                }
            } else if (tab == 2) {
                if (state.loading && state.likes.isEmpty()) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        ) { CircularProgressIndicator() }
                    }
                }
                items(state.likes, key = { "l_${it.id}" }) { post ->
                    PostCard(
                        post = post,
                        baseUrl = com.starlr.app.ui.BuildConfigAware.baseUrl,
                        onOpen = { onOpenPost(post.id) },
                        onLike = null,
                        onFavorite = null,
                        onAuthorClick = { onOpenUser(post.authorName) },
                        showCategory = true,
                    )
                    Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
                }
                if (state.likeHasMore) {
                    item {
                        TextButton(onClick = { vm.loadMore(2) }, modifier = Modifier.fillMaxWidth()) { Text("加载更多") }
                    }
                }
            } else {
                if (state.loading && state.replies.isEmpty()) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        ) { CircularProgressIndicator() }
                    }
                }
                items(state.replies, key = { "r_${it.id}" }) { reply ->
                    ReplyRow(reply = reply, onOpenPost = onOpenPost, onOpenUser = onOpenUser)
                    Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
                }
                if (state.replyHasMore) {
                    item {
                        TextButton(onClick = { vm.loadMore(1) }, modifier = Modifier.fillMaxWidth()) { Text("加载更多") }
                    }
                }
            }

            // 空态：按当前 tab 对应列表判断（帖子空态看 posts、回复 tab 看 replies、喜欢 tab 看 likes）
            val currentTabEmpty = when (tab) {
                0 -> state.posts.isEmpty()
                2 -> state.likes.isEmpty()
                else -> state.replies.isEmpty()
            }
            if (currentTabEmpty && !state.loading) {
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 64.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        EmptyGlyph("✦")
                        Spacer(Modifier.height(10.dp))
                        // 加载失败显示具体错误（含 HTTP 状态与后端 code/message），便于排查
                        Text(
                            state.error ?: when (tab) {
                                0 -> "还没有帖子"
                                2 -> "还没有喜欢的帖子"
                                else -> "还没有回复"
                            },
                            color = if (state.error != null) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                        if (state.error != null) {
                            Spacer(Modifier.height(12.dp))
                            TextButton(onClick = { vm.refresh() }) { Text("重试") }
                        }
                    }
                }
            }
        }
    }

    viewerUrl?.let { url ->
        com.starlr.app.ui.components.ImageViewerDialog(
            images = listOf(url),
            initialIndex = 0,
            onDismiss = { viewerUrl = null },
        )
    }
}

/** 主页统计项：数值 + 标签 */
@Composable
private fun ProfileStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 用户主页的回复行（关联所属帖子，点击跳详情） */
@Composable
private fun ReplyRow(reply: Reply, onOpenPost: (String) -> Unit, onOpenUser: (String) -> Unit = {}) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !reply.postId.isNullOrBlank()) { reply.postId?.let(onOpenPost) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        // 作者行：头像 + 昵称（昵称优先，空则用户名）
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(
                url = com.starlr.app.ui.components.avatarUrl(
                    reply.authorAvatar,
                    reply.authorUid,
                    com.starlr.app.ui.BuildConfigAware.baseUrl,
                ),
                name = (reply.authorNickname?.takeIf { it.isNotBlank() } ?: reply.authorName).ifBlank { "用户" },
                size = 28.dp,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                (reply.authorNickname?.takeIf { it.isNotBlank() } ?: reply.authorName).ifBlank { reply.authorName },
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable(enabled = reply.authorName.isNotBlank()) { onOpenUser(reply.authorName) },
            )
        }
        Spacer(Modifier.height(4.dp))
        reply.postTitle?.let {
            Text(
                "回复：$it",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
        }
        Text(
            com.starlr.app.ui.components.stripMarkdown(reply.content),
            fontSize = 14.sp,
            lineHeight = 20.sp,
            maxLines = 4,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            com.starlr.app.ui.components.relativeTime(reply.createdAt),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
