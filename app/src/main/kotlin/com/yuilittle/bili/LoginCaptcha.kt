package com.yuilittle.bili

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.view.Gravity
import android.view.Window
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

private const val CAPTCHA_PAGE = "https://appassets.androidplatform.net/"
private const val CAPTCHA_SOURCES = "https://*.geetest.com https://*.geevisit.com"

@SuppressLint("SetJavaScriptEnabled")
internal fun showLoginCaptcha(
    context: Context,
    gt: String,
    challenge: String,
    onRefresh: () -> Unit,
    onCancel: () -> Unit,
    onVerified: (String, String, String) -> Unit
): Dialog {
    val c = Ds.colors
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = Ds.card(context, c.surface, c.lineSoft, Ds.Radius.dialog)
        Ds.clipRounded(this, Ds.Radius.dialog)
    }
    val web = WebView(context).apply {
        setBackgroundColor(Color.TRANSPARENT)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            useWideViewPort = true
            loadWithOverviewMode = true
        }
    }
    var channel: WebMessagePort? = null
    val dialog = object : Dialog(context) {
        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            channel?.close()
            channel = null
            root.removeView(web)
            web.stopLoading()
            web.destroy()
        }
    }.apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setCanceledOnTouchOutside(true)
        setOnCancelListener { onCancel() }
    }
    fun finish(action: () -> Unit) {
        if (!dialog.isShowing) return
        dialog.dismiss()
        action()
    }

    val header = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(Ds.Space.lg), dp(Ds.Space.xs), dp(Ds.Space.sm), dp(Ds.Space.xs))
    }
    val title = TextView(context).apply {
        text = "安全验证"
        textSize = 17f
        typeface = Ds.display(true)
        setTextColor(c.text)
    }
    header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
    fun addAction(label: String, color: Int, action: () -> Unit) {
        header.addView(TextView(context).apply {
            text = label
            textSize = 14f
            typeface = Ds.body(true)
            setTextColor(color)
            gravity = Gravity.CENTER
            minimumWidth = dp(Ds.Space.huge)
            minimumHeight = dp(Ds.Space.huge)
            isFocusable = true
            Ds.bindPressFeedback(this)
            setOnClickListener { action() }
        })
    }
    addAction("刷新", c.accent) { finish(onRefresh) }
    addAction("取消", c.muted) { dialog.cancel() }
    root.addView(header, LinearLayout.LayoutParams(-1, -2))
    root.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))

    web.webViewClient = object : WebViewClient() {
        @Deprecated("Android 6")
        override fun shouldOverrideUrlLoading(view: WebView, url: String) = true
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val uri = request.url
            if (request.isForMainFrame && uri.toString() == CAPTCHA_PAGE) {
                return WebResourceResponse("text/html", "UTF-8", captchaHtml.byteInputStream())
            }
            val host = uri.host.orEmpty()
            if (!request.isForMainFrame && uri.scheme == "https" && (uri.port == -1 || uri.port == 443) &&
                (host.endsWith(".geetest.com") || host.endsWith(".geevisit.com"))) return null
            return WebResourceResponse("text/plain", "UTF-8", null)
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (!dialog.isShowing || url != CAPTCHA_PAGE || channel != null) return
            val ports = view.createWebMessageChannel()
            channel = ports[0]
            ports[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
                override fun onMessage(port: WebMessagePort, message: WebMessage) {
                    if (!dialog.isShowing || channel == null) return
                    val data = message.data ?: return
                    when (data) {
                        "cancel" -> dialog.cancel()
                        "error" -> title.text = "验证异常，请刷新"
                        else -> {
                            val result = runCatching { JSONObject(data) }.getOrNull() ?: return
                            fun field(key: String) = (result.opt(key) as? String)?.takeIf { it.isNotBlank() }
                            val ch = field("geetest_challenge") ?: return
                            val validate = field("geetest_validate") ?: return
                            val seccode = field("geetest_seccode") ?: return
                            finish { onVerified(ch, validate, seccode) }
                        }
                    }
                }
            })
            val config = JSONObject().put("gt", gt).put("challenge", challenge)
            view.postWebMessage(WebMessage(config.toString(), arrayOf(ports[1])), Uri.parse(CAPTCHA_PAGE))
        }
    }
    dialog.setContentView(root)
    val heightDp = minOf(context.resources.configuration.screenHeightDp - Ds.Space.xl,
        if (LayoutMode.isTablet) 540 else 500)
    LayoutMode.applyDialogWidth(dialog, context, phoneMarginDp = Ds.Space.xl, height = context.dp(heightDp))
    dialog.show()
    web.loadUrl(CAPTCHA_PAGE)
    return dialog
}

private val captchaHtml = """
    <!doctype html><html><head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width,initial-scale=1">
    <meta http-equiv="Content-Security-Policy" content="default-src 'none'; base-uri 'none'; form-action 'none';
        script-src 'unsafe-inline' $CAPTCHA_SOURCES; style-src 'unsafe-inline' $CAPTCHA_SOURCES;
        connect-src $CAPTCHA_SOURCES; img-src data: blob: $CAPTCHA_SOURCES; font-src data: $CAPTCHA_SOURCES;
        media-src blob: $CAPTCHA_SOURCES">
    <style>body{margin:0;display:flex;height:100vh;align-items:center;justify-content:center;color:GrayText}</style>
    </head><body><span id="status">正在加载验证…</span>
    <script>
    window.addEventListener('message', function start(event) {
        if (!event.ports || event.ports.length !== 1) return;
        window.removeEventListener('message', start);
        var port = event.ports[0], config = JSON.parse(event.data);
        var hint = document.getElementById('status');
        function error() {
            hint.textContent = '验证加载失败，请刷新重试';
            port.postMessage('error');
        }
        var script = document.createElement('script');
        script.src = 'https://static.geetest.com/static/js/gt.0.5.0.js';
        script.onerror = error;
        script.onload = function () {
            initGeetest({gt: config.gt, challenge: config.challenge, product: 'bind',
                https: true, offline: false, new_captcha: true}, function (captcha) {
                captcha.onSuccess(function () {
                    var result = captcha.getValidate();
                    if (result) port.postMessage(JSON.stringify(result));
                    else error();
                });
                captcha.onClose(function () { port.postMessage('cancel'); });
                captcha.onError(error);
                captcha.onReady(function () {
                    hint.textContent = '';
                    captcha.verify();
                });
            });
        };
        document.head.appendChild(script);
    });
    </script></body></html>
""".trimIndent()
