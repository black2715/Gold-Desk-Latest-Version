package com.example.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.example.model.GoldDeskDefaults
import com.example.ui.theme.*
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

@Composable
fun TopHeader(
    currentTabTitle: String,
    isOnline: Boolean,
    isAuthLoading: Boolean,
    currentUser: FirebaseUser?,
    syncStatus: com.example.model.SyncStatus = com.example.model.SyncStatus.LocalOnly,
    onSyncNowClick: (() -> Unit)? = null,
    onSignInClick: () -> Unit,
    onSignOutClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color.White,
        shadowElevation = 1.dp,
        border = BorderStroke(1.dp, CardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f, fill = false)
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .background(Brush.linearGradient(listOf(Gold400, Gold600)), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "GD",
                        color = Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 10.sp
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "GoldDesk",
                    fontSize = 12.sp,
                    color = MutedText,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = " / ",
                    fontSize = 12.sp,
                    color = Slate400
                )
                Text(
                    text = currentTabTitle,
                    fontSize = 13.sp,
                    color = Navy800,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val (pillBg, dotColor, statusText) = when {
                    !isOnline -> Triple(Amber50, Gold500, "Offline (Local)")
                    currentUser == null -> Triple(Slate100, Slate400, "Local Storage")
                    syncStatus is com.example.model.SyncStatus.Syncing -> Triple(Amber50, Gold500, "Syncing...")
                    syncStatus is com.example.model.SyncStatus.Error -> Triple(Rose50, Rose500, "Sync Retry")
                    syncStatus is com.example.model.SyncStatus.Synced && syncStatus.pendingCount > 0 ->
                        Triple(Amber50, Gold500, "${syncStatus.pendingCount} Pending")
                    else -> Triple(Emerald50, Emerald500, "Cloud Synced")
                }

                val pillShape = RoundedCornerShape(20.dp)
                Surface(
                    shape = pillShape,
                    color = pillBg,
                    border = BorderStroke(1.dp, CardBorder),
                    modifier = Modifier
                        .then(
                            if (currentUser != null && onSyncNowClick != null) {
                                Modifier.clickable(onClick = onSyncNowClick)
                            } else {
                                Modifier
                            }
                        )
                        .testTag("sync_status_pill")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(dotColor, CircleShape)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = statusText,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Slate600,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (currentUser == null) {
                    Button(
                        onClick = onSignInClick,
                        enabled = !isAuthLoading,
                        modifier = Modifier.height(34.dp).testTag("google_signin_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Navy900,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (isAuthLoading) "Connecting..." else "Google Sign In",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    Surface(
                        onClick = onSignOutClick,
                        shape = RoundedCornerShape(10.dp),
                        color = Color.White,
                        border = BorderStroke(1.dp, CardBorder),
                        modifier = Modifier.testTag("account_profile_button")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .background(Navy900, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = (currentUser.displayName ?: currentUser.email ?: "A")
                                        .take(1).uppercase(),
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Sign out",
                                fontSize = 11.sp,
                                color = Rose600,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CloudSyncPromoBanner(
    isLoading: Boolean,
    onSignInClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = Color.Transparent
    ) {
        Box(
            modifier = Modifier
                .background(Brush.horizontalGradient(listOf(Navy900, Navy700)), RoundedCornerShape(16.dp))
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Cloud Sync — Sign in with Google",
                        color = Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 14.sp
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "All your data is saved locally right now. Sign in once to enable real-time sync across PC, tablet, and mobile.",
                        color = Slate300,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
                Button(
                    onClick = onSignInClick,
                    enabled = !isLoading,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Navy950
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("banner_signin_button")
                ) {
                    Text(
                        text = if (isLoading) "Connecting..." else "Sign In with Google",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
fun AuthErrorBanner(
    error: String,
    isLoading: Boolean = false,
    onBrowserSignInClick: (() -> Unit)? = null,
    onFallbackSignInClick: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = Rose50,
        border = BorderStroke(1.dp, Rose500.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = error,
                    color = Rose600,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Dismiss error", tint = Rose600, modifier = Modifier.size(16.dp))
                }
            }
            if (onBrowserSignInClick != null || onFallbackSignInClick != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (onBrowserSignInClick != null) {
                        Button(
                            onClick = onBrowserSignInClick,
                            enabled = !isLoading,
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Navy900, contentColor = Color.White),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Text("Browser Google Sign-In", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (onFallbackSignInClick != null) {
                        OutlinedButton(
                            onClick = onFallbackSignInClick,
                            enabled = !isLoading,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Text("Try Device Account Picker", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Navy900)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun OfflineModeBanner(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Gold600,
        contentColor = Color.White,
        shape = RoundedCornerShape(12.dp),
        shadowElevation = 4.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(Color.White, CircleShape)
            )
            Text(
                text = "Offline Mode — Changes saved locally & will sync when reconnected",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }
    }
}

@Composable
fun QuickActionButton(
    title: String,
    icon: String,
    bgColor: Color,
    textColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = Color.White,
        shadowElevation = 1.dp,
        border = BorderStroke(1.dp, CardBorder),
        modifier = modifier
            .fillMaxWidth()
            .testTag("action_${title.lowercase().replace(" ", "_")}")
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .background(bgColor, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = icon,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Black,
                    color = textColor
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = title,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = Navy800,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun SearchInput(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier.fillMaxWidth(),
        placeholder = { Text(placeholder, fontSize = 12.sp, color = Slate400) },
        leadingIcon = {
            Icon(Icons.Default.Search, contentDescription = "Search", tint = Slate400, modifier = Modifier.size(18.dp))
        },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Default.Clear, contentDescription = "Clear", tint = Slate400, modifier = Modifier.size(16.dp))
                }
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Navy700,
            unfocusedBorderColor = CardBorder,
            focusedContainerColor = Color.White,
            unfocusedContainerColor = Color.White
        )
    )
}

/**
 * Safe-area dialog container that reads the real OS WindowInsets directly from the host Activity's
 * decorView as well as the Dialog's own window so popups NEVER touch or render under the Android
 * navigation bar, IME keyboard, status bar, or display cutout.
 */
@Composable
private fun SafeAreaDialogContainer(
    onDismissRequest: () -> Unit,
    horizontalPadding: Dp = 14.dp,
    topMargin: Dp = 16.dp,
    bottomMargin: Dp = 24.dp,
    secureScreen: Boolean = false,
    content: @Composable BoxWithConstraintsScope.() -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findHostActivity() }
    val hostComposeView = LocalView.current
    val hostDecorView = remember(activity, hostComposeView) {
        activity?.window?.decorView ?: hostComposeView.rootView ?: hostComposeView
    }
    val hostSafePadding = WindowInsets.safeDrawing.asPaddingValues()
    val hostImePadding = WindowInsets.ime.asPaddingValues()
    val layoutDir = LocalLayoutDirection.current

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        val dialogView = LocalView.current
        var insetTick by remember { mutableIntStateOf(0) }

        DisposableEffect(dialogView, secureScreen) {
            val window = (dialogView as? DialogWindowProvider)?.window
                ?: (dialogView.parent as? DialogWindowProvider)?.window
            if (window != null) {
                WindowCompat.setDecorFitsSystemWindows(window, false)
                window.setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                window.setGravity(android.view.Gravity.FILL)
                window.clearFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
                if (secureScreen) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
                @Suppress("DEPRECATION")
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
            onDispose { }
        }

        DisposableEffect(dialogView, hostDecorView) {
            val prevSignature = IntArray(12) { Int.MIN_VALUE }
            val dLoc = IntArray(2)
            val hLoc = IntArray(2)
            fun checkBoundsChanged(): Boolean {
                val mask = WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
                val hIn = ViewCompat.getRootWindowInsets(hostDecorView)?.getInsets(mask)
                val dIn = ViewCompat.getRootWindowInsets(dialogView)?.getInsets(mask)
                dialogView.getLocationOnScreen(dLoc)
                hostDecorView.getLocationOnScreen(hLoc)
                val next = intArrayOf(
                    hIn?.top ?: 0,
                    hIn?.bottom ?: 0,
                    hIn?.left ?: 0,
                    hIn?.right ?: 0,
                    dIn?.top ?: 0,
                    dIn?.bottom ?: 0,
                    dIn?.left ?: 0,
                    dIn?.right ?: 0,
                    dLoc[0],
                    dLoc[1],
                    dialogView.width,
                    dialogView.height
                )
                var changed = false
                for (i in next.indices) {
                    if (prevSignature[i] != next[i]) {
                        prevSignature[i] = next[i]
                        changed = true
                    }
                }
                return changed
            }
            val insetsListener = androidx.core.view.OnApplyWindowInsetsListener { _, insets ->
                if (checkBoundsChanged()) insetTick++
                insets
            }
            val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                if (checkBoundsChanged()) insetTick++
            }
            ViewCompat.setOnApplyWindowInsetsListener(dialogView, insetsListener)
            dialogView.addOnLayoutChangeListener(layoutListener)
            hostDecorView.addOnLayoutChangeListener(layoutListener)
            ViewCompat.requestApplyInsets(dialogView)
            onDispose {
                ViewCompat.setOnApplyWindowInsetsListener(dialogView, null)
                dialogView.removeOnLayoutChangeListener(layoutListener)
                hostDecorView.removeOnLayoutChangeListener(layoutListener)
            }
        }

        val density = LocalDensity.current
        val dialogSafePadding = WindowInsets.safeDrawing.asPaddingValues()
        val dialogImePadding = WindowInsets.ime.asPaddingValues()

        val insetMask = WindowInsetsCompat.Type.systemBars() or
            WindowInsetsCompat.Type.displayCutout() or
            WindowInsetsCompat.Type.ime()
        val hostRoot = ViewCompat.getRootWindowInsets(hostDecorView)?.getInsets(insetMask)
        val dialogRoot = ViewCompat.getRootWindowInsets(dialogView)?.getInsets(insetMask)

        val osTopPx = maxOf(hostRoot?.top ?: 0, dialogRoot?.top ?: 0)
        val osBottomPx = maxOf(hostRoot?.bottom ?: 0, dialogRoot?.bottom ?: 0)
        val osLeftPx = maxOf(hostRoot?.left ?: 0, dialogRoot?.left ?: 0)
        val osRightPx = maxOf(hostRoot?.right ?: 0, dialogRoot?.right ?: 0)

        // Ensure reference to insetTick forces recomposition on any inset/layout change
        @Suppress("UNUSED_VARIABLE")
        val tick = insetTick

        val (padTopPx, padBottomPx, padLeftPx, padRightPx) = remember(
            insetTick,
            osTopPx,
            osBottomPx,
            osLeftPx,
            osRightPx,
            dialogView.width,
            dialogView.height,
            hostDecorView.width,
            hostDecorView.height
        ) {
            if (dialogView.isAttachedToWindow &&
                hostDecorView.isAttachedToWindow &&
                dialogView.height > 0 &&
                hostDecorView.height > 0
            ) {
                val dLoc = IntArray(2)
                val hLoc = IntArray(2)
                dialogView.getLocationOnScreen(dLoc)
                hostDecorView.getLocationOnScreen(hLoc)

                val safeTopScreen = hLoc[1] + osTopPx
                val safeBottomScreen = hLoc[1] + hostDecorView.height - osBottomPx
                val safeLeftScreen = hLoc[0] + osLeftPx
                val safeRightScreen = hLoc[0] + hostDecorView.width - osRightPx

                listOf(
                    (safeTopScreen - dLoc[1]).coerceAtLeast(0),
                    ((dLoc[1] + dialogView.height) - safeBottomScreen).coerceAtLeast(0),
                    (safeLeftScreen - dLoc[0]).coerceAtLeast(0),
                    ((dLoc[0] + dialogView.width) - safeRightScreen).coerceAtLeast(0)
                )
            } else {
                listOf(osTopPx, osBottomPx, osLeftPx, osRightPx)
            }
        }

        val resolvedTop = maxOf(
            with(density) { padTopPx.toDp() },
            dialogSafePadding.calculateTopPadding(),
            if (padTopPx == 0 && osTopPx == 0) hostSafePadding.calculateTopPadding() else 0.dp
        ) + topMargin

        val resolvedBottom = maxOf(
            with(density) { padBottomPx.toDp() },
            dialogSafePadding.calculateBottomPadding(),
            dialogImePadding.calculateBottomPadding(),
            hostImePadding.calculateBottomPadding(),
            if (padBottomPx == 0 && osBottomPx == 0) hostSafePadding.calculateBottomPadding() else 0.dp
        ) + bottomMargin

        val resolvedLeft = maxOf(
            with(density) { padLeftPx.toDp() },
            dialogSafePadding.calculateLeftPadding(layoutDir)
        ) + horizontalPadding

        val resolvedRight = maxOf(
            with(density) { padRightPx.toDp() },
            dialogSafePadding.calculateRightPadding(layoutDir)
        ) + horizontalPadding

        val dimInteraction = remember { MutableInteractionSource() }
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = resolvedLeft,
                    top = resolvedTop,
                    end = resolvedRight,
                    bottom = resolvedBottom
                )
                .clickable(
                    interactionSource = dimInteraction,
                    indication = null,
                    onClick = onDismissRequest
                ),
            contentAlignment = Alignment.Center,
            content = content
        )
    }
}

/**
 * Clean, spacious, keyboard-aware responsive modal dialog for Add/Edit Customer and Add/Edit Gold Loan.
 * Guaranteed strictly below the status bar / cutout and strictly above the Android navigation bar and IME.
 */
@Composable
fun GoldDeskFormDialog(
    title: String,
    subtitle: String,
    badgeText: String? = null,
    secureScreen: Boolean = false,
    onDismiss: () -> Unit,
    footerContent: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    SafeAreaDialogContainer(
        onDismissRequest = onDismiss,
        horizontalPadding = 10.dp,
        topMargin = 16.dp,
        bottomMargin = 24.dp,
        secureScreen = secureScreen
    ) {
        val cardInteraction = remember { MutableInteractionSource() }
        val availableHeight = maxHeight
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .heightIn(max = availableHeight)
                .clickable(
                    interactionSource = cardInteraction,
                    indication = null,
                    onClick = {}
                ),
            shape = RoundedCornerShape(20.dp),
            color = Color.White,
            tonalElevation = 0.dp,
            shadowElevation = 12.dp,
            border = BorderStroke(1.dp, CardBorder)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Pinned Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Slate50)
                        .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = title,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Navy900,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!badgeText.isNullOrBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = Navy900
                                ) {
                                    Text(
                                        text = badgeText,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = subtitle,
                            fontSize = 11.sp,
                            color = MutedText
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close dialog",
                            tint = Slate600
                        )
                    }
                }

                HorizontalDivider(color = CardBorder)

                // Scrollable Body
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content
                )

                HorizontalDivider(color = CardBorder)

                // Pinned Footer (always strictly above Android navigation bar)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Slate50)
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    content = footerContent
                )
            }
        }
    }
}

/**
 * Safe-area-aware alert/detail/confirmation dialog used across the entire app so every popup
 * remains strictly below the Android status bar / cutout and strictly above the Android navigation bar and IME.
 */
@Composable
fun GoldDeskAlertDialog(
    onDismissRequest: () -> Unit,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable (() -> Unit)? = null,
    containerColor: Color = Color.White,
    maxWidth: Dp = 560.dp,
    secureScreen: Boolean = false,
    modifier: Modifier = Modifier
) {
    SafeAreaDialogContainer(
        onDismissRequest = onDismissRequest,
        horizontalPadding = 16.dp,
        topMargin = 16.dp,
        bottomMargin = 24.dp,
        secureScreen = secureScreen
    ) {
        val cardInteraction = remember { MutableInteractionSource() }
        val availableHeight = maxHeight
        Surface(
            modifier = modifier
                .fillMaxWidth()
                .widthIn(max = maxWidth)
                .heightIn(max = availableHeight)
                .clickable(
                    interactionSource = cardInteraction,
                    indication = null,
                    onClick = {}
                ),
            shape = RoundedCornerShape(20.dp),
            color = containerColor,
            tonalElevation = 0.dp,
            shadowElevation = 12.dp,
            border = BorderStroke(1.dp, CardBorder)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (title != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 10.dp)
                    ) {
                        ProvideTextStyle(
                            value = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = Navy900
                            )
                        ) {
                            title()
                        }
                    }
                }
                if (text != null) {
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(
                                start = 20.dp,
                                end = 20.dp,
                                top = if (title != null) 4.dp else 18.dp,
                                bottom = 12.dp
                            )
                    ) {
                        ProvideTextStyle(
                            value = MaterialTheme.typography.bodyMedium.copy(color = Slate600)
                        ) {
                            text()
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    dismissButton?.invoke()
                    confirmButton()
                }
            }
        }
    }
}

/**
 * Safe-area-aware DatePicker popup constrained strictly below the status bar and above the navigation bar.
 */
@Composable
fun GoldDeskDatePickerDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    SafeAreaDialogContainer(
        onDismissRequest = onDismissRequest,
        horizontalPadding = 12.dp,
        topMargin = 16.dp,
        bottomMargin = 24.dp
    ) {
        val cardInteraction = remember { MutableInteractionSource() }
        val availableHeight = maxHeight
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 400.dp)
                .heightIn(max = availableHeight)
                .clickable(
                    interactionSource = cardInteraction,
                    indication = null,
                    onClick = {}
                ),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 12.dp,
            border = BorderStroke(1.dp, CardBorder)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth(),
                    content = content
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    dismissButton?.invoke()
                    confirmButton()
                }
            }
        }
    }
}

@Composable
fun NomineeRelationDropdown(
    selectedRelation: String,
    onRelationSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    testTagName: String = "nominee_relation_input"
) {
    var pickerOpen by remember { mutableStateOf(false) }
    val trimmedRelation = selectedRelation.trim()
    val matchedPreset = GoldDeskDefaults.PRESET_NOMINEE_RELATIONS.firstOrNull {
        it.equals(trimmedRelation, ignoreCase = true)
    }
    var isOtherSelected by remember {
        mutableStateOf(
            trimmedRelation.isNotEmpty() && matchedPreset == null
        )
    }

    LaunchedEffect(selectedRelation) {
        val clean = selectedRelation.trim()
        when {
            GoldDeskDefaults.isPresetNomineeRelation(clean) -> isOtherSelected = false
            clean.isNotEmpty() -> isOtherSelected = true
        }
    }

    val dropdownDisplayValue = when {
        matchedPreset != null -> matchedPreset
        isOtherSelected || trimmedRelation.isNotEmpty() -> "Other"
        else -> ""
    }
    val customOtherText = when {
        matchedPreset != null -> ""
        selectedRelation.trim().equals("Other", ignoreCase = true) -> ""
        else -> selectedRelation
    }

    if (pickerOpen) {
        GoldDeskAlertDialog(
            onDismissRequest = { pickerOpen = false },
            maxWidth = 400.dp,
            title = {
                Text(
                    text = "Select Nominee Relation",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = Navy900
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    GoldDeskDefaults.NOMINEE_RELATIONS.forEach { relation ->
                        val isSelected = if (relation == "Other") {
                            isOtherSelected || (trimmedRelation.isNotEmpty() && matchedPreset == null)
                        } else {
                            relation.equals(trimmedRelation, ignoreCase = true)
                        }
                        Surface(
                            onClick = {
                                if (relation == "Other") {
                                    isOtherSelected = true
                                    if (matchedPreset != null || trimmedRelation.isEmpty()) {
                                        onRelationSelected("Other")
                                    }
                                } else {
                                    isOtherSelected = false
                                    onRelationSelected(relation)
                                }
                                pickerOpen = false
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isSelected) Indigo50 else Slate50,
                            border = BorderStroke(1.dp, if (isSelected) Navy700 else CardBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("${testTagName}_option_${relation.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (relation == "Other") "Other (Type custom relation)" else relation,
                                    fontSize = 14.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) Navy900 else Slate600
                                )
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Selected",
                                        tint = Navy900,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pickerOpen = false }) {
                    Text("Close")
                }
            },
            dismissButton = if (trimmedRelation.isNotEmpty() || isOtherSelected) {
                {
                    TextButton(
                        onClick = {
                            isOtherSelected = false
                            onRelationSelected("")
                            pickerOpen = false
                        }
                    ) {
                        Text("Clear", color = Rose600, fontWeight = FontWeight.SemiBold)
                    }
                }
            } else null
        )
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = dropdownDisplayValue,
                onValueChange = {},
                readOnly = true,
                enabled = false,
                label = { Text("Nominee Relation") },
                trailingIcon = {
                    Icon(
                        imageVector = Icons.Default.ArrowDropDown,
                        contentDescription = "Select nominee relation",
                        tint = Slate600
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    disabledTextColor = Navy900,
                    disabledBorderColor = CardBorder,
                    disabledLabelColor = Slate600,
                    disabledPlaceholderColor = Slate400,
                    disabledTrailingIconColor = Slate600,
                    disabledContainerColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(testTagName)
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { pickerOpen = true }
            )
        }

        if (isOtherSelected) {
            OutlinedTextField(
                value = customOtherText,
                onValueChange = { typed ->
                    isOtherSelected = true
                    onRelationSelected(if (typed.isBlank()) "Other" else typed)
                },
                label = { Text("Specify Relation") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false),
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Color.White,
                    unfocusedContainerColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("${testTagName}_other")
            )
        }
    }
}

private val decodedBitmapCache: LruCache<String, Bitmap> by lazy {
    val maxKb = ((Runtime.getRuntime().maxMemory() / 1024L) / 8L).toInt().coerceIn(4 * 1024, 24 * 1024)
    object : LruCache<String, Bitmap>(maxKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }
}

private fun bitmapCacheKey(
    dataUrl: String,
    maxDimensionPx: Int,
    cacheId: String? = null
): String {
    if (!cacheId.isNullOrBlank()) {
        return "$maxDimensionPx:id:$cacheId:${dataUrl.length}"
    }
    val headHash = dataUrl.take(48).hashCode()
    val tailHash = dataUrl.takeLast(32).hashCode()
    return "$maxDimensionPx:${dataUrl.length}:$headHash:$tailHash"
}

private fun isImageDataUrl(dataUrl: String): Boolean {
    if (dataUrl.isBlank()) return false
    return !(dataUrl.startsWith("data:application/", ignoreCase = true) && !dataUrl.startsWith("data:image/", ignoreCase = true))
}

private fun peekDecodedDataUrlBitmap(
    dataUrl: String,
    maxDimensionPx: Int,
    cacheId: String? = null
): Bitmap? {
    if (!isImageDataUrl(dataUrl)) return null
    return decodedBitmapCache.get(bitmapCacheKey(dataUrl, maxDimensionPx, cacheId))
}

fun decodeDataUrlBitmap(dataUrl: String): Bitmap? = decodeDataUrlBitmap(dataUrl, maxDimensionPx = 0)

fun decodeDataUrlBitmap(
    dataUrl: String,
    maxDimensionPx: Int,
    cacheId: String? = null
): Bitmap? {
    if (!isImageDataUrl(dataUrl)) return null
    val cacheKey = bitmapCacheKey(dataUrl, maxDimensionPx, cacheId)
    decodedBitmapCache.get(cacheKey)?.let { return it }
    return try {
        val commaIdx = dataUrl.indexOf(',')
        val base64Part = if (commaIdx >= 0) dataUrl.substring(commaIdx + 1) else dataUrl
        val bytes = Base64.decode(base64Part, Base64.DEFAULT)
        val preferRgb565 = maxDimensionPx in 1..640
        val decoded = if (maxDimensionPx > 0) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sampleSize = 1
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            if (longest > maxDimensionPx) {
                while ((longest / (sampleSize * 2)) >= maxDimensionPx) {
                    sampleSize *= 2
                }
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                if (preferRgb565) {
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } else {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
        if (decoded != null) {
            decoded.prepareToDraw()
            decodedBitmapCache.put(cacheKey, decoded)
        }
        decoded
    } catch (_: Exception) {
        null
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private val bitmapDecodeDispatcher = Dispatchers.Default.limitedParallelism(2)

@Composable
fun rememberDecodedDataUrlBitmap(
    dataUrl: String?,
    maxDimensionPx: Int = 512,
    cacheId: String? = null
): Bitmap? {
    val cleanUrl = dataUrl?.takeIf { it.isNotBlank() } ?: return null
    if (!isImageDataUrl(cleanUrl)) return null
    val cacheKey = remember(cacheId, cleanUrl.length, maxDimensionPx) {
        bitmapCacheKey(cleanUrl, maxDimensionPx, cacheId)
    }
    val initialCached = remember(cacheKey) {
        decodedBitmapCache.get(cacheKey)
    }
    val bitmapState = produceState<Bitmap?>(initialValue = initialCached, key1 = cacheKey) {
        if (value == null) {
            delay(36)
            value = withContext(bitmapDecodeDispatcher) {
                decodeDataUrlBitmap(cleanUrl, maxDimensionPx, cacheId)
            }
        }
    }
    return bitmapState.value
}

fun decodeDataUrlBytes(dataUrl: String): ByteArray? {
    if (dataUrl.isBlank()) return null
    return try {
        val commaIdx = dataUrl.indexOf(',')
        val base64Part = if (commaIdx >= 0) dataUrl.substring(commaIdx + 1) else dataUrl
        Base64.decode(base64Part, Base64.DEFAULT)
    } catch (_: Exception) {
        null
    }
}
