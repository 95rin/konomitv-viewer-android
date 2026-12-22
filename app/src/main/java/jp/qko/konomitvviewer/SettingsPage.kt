package jp.qko.konomitvviewer

import android.content.Context
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.widget.doOnTextChanged
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class SettingsPage(
    context: Context,
    private val scope: CoroutineScope,
    private val settings: SettingsStore,
    private val api: ApiClient,
    private val sync: ClientSync,
    private val features: ServerFeatureDialogs,
    onCheckUpdate: () -> Unit,
    private val onConnectionSaved: () -> Unit,
) : ScrollView(context) {
    private val rowMarker = Any()
    private val form = object : LinearLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = minOf(MeasureSpec.getSize(widthMeasureSpec), context.dp(640))
            super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
        }
    }.apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(20), context.dp(16), context.dp(20), context.dp(24))
        isFocusableInTouchMode = true
    }
    private val url: Field
    private val clientID: Field
    private val clientSecret: Field
    private val save: MaterialButton
    private val saveStatus: TextView
    private val username: Field
    private val password: Field
    private val loginButton: MaterialButton
    private val logoutRow: LinearLayout
    private val accountStatus: TextView
    private val loginFeedback: TextView
    private val syncToggle = SwitchMaterial(context)
    private val syncFeedback: TextView
    private val trash: LinearLayout
    private val extensions: LinearLayout
    private var renderingSync = false
    private var versionTaps = 0

    init {
        section("接続先")
        url = field("接続先 URL", InputType.TYPE_TEXT_VARIATION_URI, settings.rawURLString)
        section("Cloudflare Access")
        clientID = field("Client ID", InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, settings.cfClientID)
        clientSecret = field("Client Secret", InputType.TYPE_TEXT_VARIATION_PASSWORD, settings.cfClientSecret)
        save = button("保存", ::saveConnection)
        saveStatus = status()

        section("アカウント")
        accountStatus = detail()
        row("ログイン状態", accountStatus)
        username = field("ユーザー名", InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, settings.username)
        password = field("パスワード", InputType.TYPE_TEXT_VARIATION_PASSWORD, settings.password)
        loginButton = button("ログイン", ::login)
        logoutRow = link("ログアウト", ::logout)
        loginFeedback = status()

        section("同期")
        syncToggle.contentDescription = "設定をデバイス間で同期する"
        row("設定をデバイス間で同期する", syncToggle)
        syncFeedback = status()
        link("同期する設定", features::syncedSettings)

        section("IPTV")
        val playlist = field("M3U プレイリスト URL", InputType.TYPE_TEXT_VARIATION_PASSWORD, settings.iptvUrl)
        val target = android.widget.Spinner(context).apply {
            adapter = android.widget.ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item,
                listOf("端末", "サーバー"))
            setSelection(if (settings.iptvRecTarget == "server") 1 else 0)
        }
        row("録画先", target)
        val serverUrl = field("サーバーURL", InputType.TYPE_TEXT_VARIATION_URI, settings.iptvServerUrl)
        val token = field("トークン", InputType.TYPE_TEXT_VARIATION_PASSWORD, settings.iptvServerToken)
        for (secret in listOf(playlist, token)) {
            secret.input.transformationMethod = android.text.method.PasswordTransformationMethod.getInstance()
        }
        button("IPTV 設定を保存") {
            settings.iptvUrl = playlist.value
            settings.iptvRecTarget = if (target.selectedItemPosition == 1) "server" else "local"
            settings.iptvServerUrl = serverUrl.value
            settings.iptvServerToken = token.value
            android.widget.Toast.makeText(context, "IPTV 設定を保存しました", android.widget.Toast.LENGTH_SHORT).show()
        }

        section("再生")
        val adaptiveQualityLabel = "回線状態に応じて画質を自動で下げる"
        val adaptiveQualityToggle = SwitchMaterial(context).apply {
            contentDescription = adaptiveQualityLabel
            isChecked = settings.adaptiveQualityEnabled
            setOnCheckedChangeListener { _, checked -> settings.adaptiveQualityEnabled = checked }
        }
        row(adaptiveQualityLabel, adaptiveQualityToggle)
        val stagedStartupLabel = "低画質で先に表示してから画質を上げる（ライブ）"
        row(stagedStartupLabel, SwitchMaterial(context).apply {
            contentDescription = stagedStartupLabel
            isChecked = settings.stagedStartupEnabled
            setOnCheckedChangeListener { _, checked -> settings.stagedStartupEnabled = checked }
        })

        val returnLabel = "再生終了後に一覧へ戻る（録画）"
        row(returnLabel, SwitchMaterial(context).apply {
            contentDescription = returnLabel
            isChecked = settings.returnAfterPlayback
            setOnCheckedChangeListener { _, checked -> settings.returnAfterPlayback = checked }
        })

        section("CM")
        row("CM 自動スキップ", SwitchMaterial(context).apply {
            contentDescription = "CM 自動スキップ"
            isChecked = settings.cmAutoSkip
            setOnCheckedChangeListener { _, checked -> settings.cmAutoSkip = checked }
        })
        val port = detail(settings.cmPort.toString())
        row("CM ヘルパーのポート", port) {
            val input = android.widget.EditText(context).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(settings.cmPort.toString())
                selectAll()
            }
            val dialog = MaterialAlertDialogBuilder(context).setTitle("CM ヘルパーのポート")
                .setView(input).setNegativeButton("キャンセル", null).setPositiveButton("保存", null).show()
            dialog.getButton(-1).setOnClickListener {
                val value = input.text.toString().toIntOrNull()
                if (value == null || value !in 1..65535) {
                    input.error = "1〜65535 を入力してください"
                } else {
                    if (settings.cmPort != value) {
                        settings.cmPort = value
                        api.cm.clear()
                        port.text = value.toString()
                    }
                    dialog.dismiss()
                }
            }
        }

        section("番組・録画")
        link("番組表の表示設定", features::timetableSettings)
        link("マイリスト", features::mylist)
        link("視聴履歴", features::history)
        link("録画予約", features::recordingMenu)
        trash = link("ゴミ箱", features::trash)
        extensions = link("拡張オプション", ::extensionDialog)

        section("アプリ")
        @Suppress("DEPRECATION")
        val versionName = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        row("バージョン", detail(versionName.orEmpty())) {
            if (!settings.extensionsUnlocked && ++versionTaps >= 7) {
                settings.extensionsUnlocked = true
                versionTaps = 0
                updateExtensionOptions()
            }
        }
        link("アップデートを確認", onCheckUpdate)
        syncToggle.setOnCheckedChangeListener { _, checked ->
            if (!renderingSync) {
                settings.syncSettings = checked
                syncFeedback.text = ""
                if (checked) refreshSync()
            }
        }
        isFillViewport = true
        addView(form, LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL))
        updateLoginStatus()
        updateExtensionOptions()
        if (settings.isLoggedIn) refreshSync(adopt = true)
    }

    private fun refreshSync(adopt: Boolean = false, forceReset: Boolean = false) {
        val account = sync.identity
        scope.launch {
            try {
                val before = settings.clientSettings
                if (adopt && !sync.enabled) sync.adoptOnLogin()
                if (sync.enabled) sync.refresh()
                if (sync.enabled) startup("sync_response")
                if (sync.identity == account && sync.enabled) {
                    syncFeedback.text = "サーバーの利用者設定を反映しました。"
                    if (forceReset || settings.clientSettings != before) onConnectionSaved()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (sync.identity == account && sync.enabled) syncFeedback.text =
                    "同期できませんでした。端末に保存した設定を使用します。"
            } finally {
                updateLoginStatus()
            }
        }
    }

    private fun updateExtensionOptions() {
        extensions.isVisible = settings.extensionsUnlocked
        trash.isVisible = settings.trashEnabled
    }

    private fun extensionDialog() {
        val options = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(24), context.dp(8), context.dp(24), context.dp(8))
        }
        val dialog = MaterialAlertDialogBuilder(context).setTitle("拡張オプション")
            .setView(options).setPositiveButton("閉じる", null).create()
        fun toggle(label: String, initial: Boolean, apply: (Boolean) -> Unit) {
            options.addView(SwitchMaterial(context).apply {
                text = label
                isChecked = initial
                setOnCheckedChangeListener { _, checked -> apply(checked); updateExtensionOptions() }
            })
        }
        toggle("拡張オプションを使用", settings.extensionsUnlocked) {
            settings.extensionsUnlocked = it
            if (!it) dialog.dismiss()
        }
        toggle("録画の保護", settings.protectionEnabled) { settings.protectionEnabled = it }
        toggle("ゴミ箱", settings.trashEnabled) { settings.trashEnabled = it }
        dialog.show()
        dialog.window?.showRemoteFocus()
    }

    private fun saveConnection() {
        val wasLoggedIn = settings.isLoggedIn
        val oldDestination = settings.baseURL
        val oldHeaders = settings.cfAccessHeaders
        settings.saveConnection(url.value, clientID.value, clientSecret.value)
        if (settings.baseURL != oldDestination || settings.cfAccessHeaders != oldHeaders) {
            onConnectionSaved()
        }
        if (settings.baseURL != oldDestination) {
            if (wasLoggedIn) password.input.text?.clear()
            loginFeedback.text = ""
            syncFeedback.text = ""
            updateLoginStatus()
        }
        dismissKeyboard()
        saveStatus.text = if (settings.baseURL != null || url.value.isBlank()) {
            "保存しました。"
        } else {
            "URL が正しくありません。入力を見直してください。"
        }
    }

    private fun login() {
        val name = username.value.trim()
        val secret = password.value
        if (name.isEmpty() || secret.isEmpty()) {
            loginFeedback.text = "ユーザー名とパスワードを入力してください。"
            return
        }
        if (settings.baseURL == null) {
            loginFeedback.text = "先に接続先 URL を保存してください。"
            return
        }
        dismissKeyboard()
        loginButton.isEnabled = false
        save.isEnabled = false
        loginFeedback.text = "ログイン中…"
        scope.launch {
            try {
                api.login(name, secret)
                username.input.setText(settings.username)
                password.input.text?.clear()
                loginFeedback.text = "ログインしました。"
                updateLoginStatus()
                refreshSync(adopt = true, forceReset = true)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                loginFeedback.text =
                    "ログインできませんでした。ユーザー名とパスワード、接続先を確認してください。"
            } finally {
                loginButton.isEnabled = true
                save.isEnabled = true
            }
        }
    }

    private fun logout() {
        settings.clearLogin()
        api.cm.clear()
        syncFeedback.text = ""
        onConnectionSaved()
        password.input.text?.clear()
        updateLoginStatus()
        loginFeedback.text = "ログアウトしました。"
    }

    private fun updateLoginStatus() {
        val loggedIn = settings.isLoggedIn
        accountStatus.text = if (loggedIn) settings.username else "未ログイン"
        username.layout.isVisible = !loggedIn
        password.layout.isVisible = !loggedIn
        loginButton.isVisible = !loggedIn
        logoutRow.isVisible = loggedIn
        renderingSync = true
        syncToggle.isEnabled = loggedIn
        syncToggle.isChecked = settings.syncSettings
        renderingSync = false
    }

    private fun dismissKeyboard() {
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        form.requestFocus()
    }

    private fun field(label: String, variation: Int, initial: String): Field {
        val layout = TextInputLayout(context).apply { hint = label }
        val input = TextInputEditText(layout.context).apply {
            setSingleLine()
            allowRemoteExitFromEditor()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or variation
            typeface = Typeface.DEFAULT
            imeOptions = EditorInfo.IME_FLAG_FORCE_ASCII or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setText(initial)
        }
        layout.addView(input, LinearLayout.LayoutParams(-1, -2))
        form.addView(layout, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = context.dp(12)
        })
        return Field(layout, input)
    }

    private fun button(label: String, action: () -> Unit) = MaterialButton(context).apply {
        text = label
        setOnClickListener { action() }
        form.addView(this, LinearLayout.LayoutParams(-2, -2).apply { topMargin = context.dp(8) })
    }

    private fun section(label: String) {
        form.addView(TextView(context).apply {
            text = label
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorPrimary))
            setPadding(0, context.dp(if (form.childCount == 0) 8 else 24), 0, context.dp(4))
            ViewCompat.setAccessibilityHeading(this, true)
        })
    }

    private fun detail(label: String = "") = TextView(context).apply {
        text = label
        textSize = 14f
        maxWidth = context.dp(168)
        setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
    }

    private fun link(label: String, action: () -> Unit) =
        row(label, android.widget.ImageView(context).apply {
            setImageResource(R.drawable.ic_chevron_end)
            imageTintList = android.content.res.ColorStateList.valueOf(
                MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, action)

    private fun row(label: String, end: View, action: (() -> Unit)? = null) =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = context.dp(52)
                setPaddingRelative(context.dp(4), context.dp(6), context.dp(4), context.dp(6))
                addView(TextView(context).apply {
                    text = label
                    textSize = 16f
                    setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurface))
                    setPaddingRelative(0, 0, context.dp(12), 0)
                    if (end is SwitchMaterial) importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(end, LinearLayout.LayoutParams(-2, -2))
                if (action != null) {
                    isFocusable = true
                    context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).use {
                        setBackgroundResource(it.getResourceId(0, 0))
                    }
                    setOnClickListener { action() }
                } else if (end is SwitchMaterial) {
                    setOnClickListener { if (end.isEnabled) end.toggle() }
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                }
            })
            val previous = form.getChildAt(form.childCount - 1)
            if (previous is LinearLayout && previous.tag === rowMarker) {
                addView(View(context).apply {
                    setBackgroundColor(MaterialColors.getColor(this, MaterialR.attr.colorOutlineVariant))
                }, 0, LinearLayout.LayoutParams(-1, context.dp(1)).apply {
                    marginStart = context.dp(4)
                    marginEnd = context.dp(4)
                })
            }
            tag = rowMarker
            form.addView(this, LinearLayout.LayoutParams(-1, -2))
        }

    private fun status() = TextView(context).apply {
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        visibility = GONE
        doOnTextChanged { value, _, _, _ -> isVisible = !value.isNullOrEmpty() }
        setTextAppearance(R.style.TextAppearance_Viewer_Body)
        setPadding(0, context.dp(4), 0, context.dp(12))
        form.addView(this, LinearLayout.LayoutParams(-1, -2))
    }

    private class Field(val layout: TextInputLayout, val input: TextInputEditText) {
        val value: String get() = input.text.toString()
    }
}
