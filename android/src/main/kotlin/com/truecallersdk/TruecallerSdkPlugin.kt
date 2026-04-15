/*
 * TRUECALLER SDK COPYRIGHT, TRADEMARK AND LICENSE NOTICE
 *
 * Copyright © 2015-Present, True Software Scandinavia AB. All rights reserved.
 *
 * Truecaller and Truecaller SDK are registered trademark of True Software Scandinavia AB.
 *
 * In accordance with the Truecaller SDK Agreement available
 * here (https://developer.truecaller.com/Truecaller-sdk-product-license-agreement-RoW.pdf)
 * accepted and agreed between You and Your respective Truecaller entity, You are granted a
 * limited, non-exclusive, non-sublicensable, non-transferable, royalty-free, license to use the
 * Truecaller SDK Product in object code form only, solely for the purpose of using
 * the Truecaller SDK Product with the applications and APIs provided by Truecaller.
 *
 * THE TRUECALLER SDK PRODUCT IS PROVIDED BY THE COPYRIGHT HOLDER AND AUTHOR “AS IS”,
 * WITHOUT WARRANTY OF ANY KIND,EXPRESS OR IMPLIED,INCLUDING BUT NOT LIMITED
 * TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE,
 * SOFTWARE QUALITY,PERFORMANCE,DATA ACCURACY AND NON-INFRINGEMENT. IN NO
 * EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY DIRECT,
 * INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES OR
 * OTHER LIABILITY INCLUDING BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE
 * GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
 * INTERRUPTION: HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY,WHETHER IN
 * CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THE TRUECALLER SDK PRODUCT OR THE USE
 * OR OTHER DEALINGS IN THE TRUECALLER SDK PRODUCT, EVEN IF ADVISED OF THE
 * POSSIBILITY OF SUCH DAMAGE. AS A RESULT, BY INTEGRATING THE TRUECALLER SDK
 * PRODUCT YOU ARE ASSUMING THE ENTIRE RISK AS TO ITS QUALITY AND PERFORMANCE.
 */

package com.truecallersdk

import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.NonNull
import androidx.fragment.app.FragmentActivity
import com.google.gson.Gson
import com.truecaller.android.sdk.common.TrueException
import com.truecaller.android.sdk.common.VerificationCallback
import com.truecaller.android.sdk.common.VerificationDataBundle
import com.truecaller.android.sdk.common.models.TrueProfile
import com.truecaller.android.sdk.oAuth.CodeVerifierUtil
import com.truecaller.android.sdk.oAuth.OAuthThemeOptions
import com.truecaller.android.sdk.oAuth.TcOAuthCallback
import com.truecaller.android.sdk.oAuth.TcOAuthData
import com.truecaller.android.sdk.oAuth.TcOAuthError
import com.truecaller.android.sdk.oAuth.TcSdk
import com.truecaller.android.sdk.oAuth.TcSdkOptions
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.MethodChannel.MethodCallHandler
import io.flutter.plugin.common.MethodChannel.Result
import java.util.Locale

const val TAG = "TruecallerSdkPlugin"
const val INITIALIZE_SDK = "initializeSDK"
const val IS_OAUTH_FLOW_USABLE = "isOAuthFlowUsable"
const val SET_LOCALE = "setLocale"
const val SET_THEME = "setTheme"
const val GENERATE_RANDOM_CODE_VERIFIER = "generateRandomCodeVerifier"
const val GENERATE_CODE_CHALLENGE = "generateCodeChallenge"
const val SET_CODE_CHALLENGE = "setCodeChallenge"
const val SET_OAUTH_SCOPES = "setOAuthScopes"
const val SET_OAUTH_STATE = "setOAuthState"
const val GET_AUTHORIZATION_CODE = "getAuthorizationCode"
const val REQUEST_VERIFICATION = "requestVerification"
const val VERIFY_OTP = "verifyOtp"
const val VERIFY_MISSED_CALL = "verifyMissedCall"
const val TC_METHOD_CHANNEL = "tc_method_channel"
const val TC_EVENT_CHANNEL = "tc_event_channel"

/** TruecallerSdkPlugin */
public class TruecallerSdkPlugin : FlutterPlugin, MethodCallHandler, EventChannel.StreamHandler,
    ActivityAware {

    /** The MethodChannel that will the communication between Flutter and native Android
     * This local reference serves to register the plugin with the Flutter Engine and unregister it
     * when the Flutter Engine is detached from the Activity
     **/
    private var methodChannel: MethodChannel? = null
    private var eventChannel: EventChannel? = null
    private var eventSink: EventChannel.EventSink? = null
    private var activity: FragmentActivity? = null
    private var binding: ActivityPluginBinding? = null
    private var launcher: ActivityResultLauncher<Intent>? = null
    private val gson = Gson()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var isInitializing = false

    override fun onAttachedToEngine(@NonNull flutterPluginBinding: FlutterPlugin.FlutterPluginBinding) {
        onAttachedToEngine(flutterPluginBinding.binaryMessenger)
    }

    private fun onAttachedToEngine(messenger: BinaryMessenger) {
        methodChannel = MethodChannel(messenger, TC_METHOD_CHANNEL)
        methodChannel?.setMethodCallHandler(this)
        eventChannel = EventChannel(messenger, TC_EVENT_CHANNEL)
        eventChannel?.setStreamHandler(this)
    }

    override fun onMethodCall(@NonNull call: MethodCall, @NonNull result: Result) {
        when (call.method) {
            INITIALIZE_SDK -> {
                val options = getTcSdkOptions(call)
                if (options == null) {
                    result.error("UNAVAILABLE", "Activity not available.", null)
                    return
                }

                val alreadyInitialized = try {
                    TcSdk.getInstance() != null
                } catch (_: RuntimeException) {
                    false
                }
                if (alreadyInitialized) {
                    result.success(null)
                    return
                }

                synchronized(this) {
                    if (isInitializing) {
                        result.error("INIT_IN_PROGRESS", "SDK initialization already in progress.", null)
                        return
                    }
                    isInitializing = true
                }

                // Move blocking ContentResolver.query() off the main thread
                Thread {
                    try {
                        TcSdk.init(options)
                        mainHandler.post {
                            result.success(null)
                        }
                    } catch (e: Exception) {
                        mainHandler.post {
                            result.error("INIT_FAILED", e.message ?: "Unknown error", null)
                        }
                    } finally {
                        synchronized(this) {
                            isInitializing = false
                        }
                    }
                }.apply {
                    name = "tc-sdk-init-thread"
                    start()
                }
            }

            IS_OAUTH_FLOW_USABLE -> {
                val usable = try {
                    TcSdk.getInstance()?.isOAuthFlowUsable == true
                } catch (_: RuntimeException) {
                    false
                }
                result.success(usable)
            }

            SET_LOCALE -> {
                val instance = TcSdk.getInstance()
                    ?: return result.error("UNAVAILABLE", "SDK not initialized.", null)
                call.argument<String>(Constants.LOCALE)?.takeUnless(String::isBlank)?.let { localeTag ->
                    val locale = Locale.forLanguageTag(localeTag)
                        .takeIf { it.language.isNotBlank() }
                        ?: Locale(localeTag)
                    instance.setLocale(locale)
                }
                result.success(null)
            }

            SET_THEME -> {
                val instance = TcSdk.getInstance()
                    ?: return result.error("UNAVAILABLE", "SDK not initialized.", null)
                call.argument<Int>(Constants.THEME)?.let {
                    val theme = when (it) {
                        1 -> OAuthThemeOptions.DARK
                        else -> OAuthThemeOptions.LIGHT
                    }
                    instance.setTheme(theme)
                }
                result.success(null)
            }

            GENERATE_RANDOM_CODE_VERIFIER -> {
                result.success(CodeVerifierUtil.generateRandomCodeVerifier())
            }

            GENERATE_CODE_CHALLENGE -> {
                val codeVerifier = call.argument<String>(Constants.CODE_VERIFIER)
                    ?: return result.error("Invalid argument", "codeVerifier cannot be null", null)
                result.success(CodeVerifierUtil.getCodeChallenge(codeVerifier))
            }

            SET_CODE_CHALLENGE -> {
                val instance = TcSdk.getInstance()
                    ?: return result.error("UNAVAILABLE", "SDK not initialized.", null)
                call.argument<String>(Constants.CODE_CHALLENGE)?.let {
                    instance.setCodeChallenge(it)
                }
                result.success(null)
            }

            SET_OAUTH_SCOPES -> {
                val instance = TcSdk.getInstance()
                    ?: return result.error("UNAVAILABLE", "SDK not initialized.", null)
                call.argument<List<String>>(Constants.SCOPES)?.let {
                    instance.setOAuthScopes(it.toTypedArray())
                }
                result.success(null)
            }

            SET_OAUTH_STATE -> {
                val instance = TcSdk.getInstance()
                    ?: return result.error("UNAVAILABLE", "SDK not initialized.", null)
                call.argument<String>(Constants.OAUTH_STATE)?.let {
                    instance.setOAuthState(it)
                }
                result.success(null)
            }

            GET_AUTHORIZATION_CODE -> {
                val instance = TcSdk.getInstance()
                    ?: return result.error("UNAVAILABLE", "SDK not initialized.", null)
                launcher?.let { launcher ->
                    activity?.let {
                        instance.getAuthorizationCode(it, launcher)
                        result.success(null)
                    }
                        ?: result.error(
                            "UNAVAILABLE",
                            "Activity not available.",
                            null
                        )
                } ?: result.error(
                    "UNAVAILABLE",
                    "Launcher not initialized.",
                    null
                )
            }

            REQUEST_VERIFICATION -> {
                val instance = TcSdk.getInstance()
                    ?: return result.error("UNAVAILABLE", "SDK not initialized.", null)
                val phoneNumber =
                    call.argument<String>(Constants.PH_NO)?.takeUnless(String::isBlank)
                        ?: return result.error("Invalid phone", "Can't be null or empty", null)
                val countryISO = call.argument<String>(Constants.COUNTRY_ISO) ?: "IN"
                activity?.let {
                    try {
                        instance.requestVerification(
                            countryISO,
                            phoneNumber,
                            verificationCallback,
                            it
                        )
                        result.success(null)
                    } catch (e: RuntimeException) {
                        result.error(
                            "REQUEST_VERIFICATION_FAILED",
                            e.message ?: "Verification request failed",
                            null
                        )
                    }
                } ?: result.error("UNAVAILABLE", "Activity not available.", null)
            }

            VERIFY_OTP -> {
                val instance = TcSdk.getInstance()
                    ?: return result.error("UNAVAILABLE", "SDK not initialized.", null)
                val firstName =
                    call.argument<String>(Constants.FIRST_NAME)?.takeUnless(String::isBlank)
                        ?: return result.error("Invalid name", "Can't be null or empty", null)
                val lastName = call.argument<String>(Constants.LAST_NAME) ?: ""
                val trueProfile = TrueProfile.Builder(firstName, lastName).build()
                val otp = call.argument<String>(Constants.OTP)?.takeUnless(String::isBlank)
                    ?: return result.error("Invalid otp", "Can't be null or empty", null)
                instance.verifyOtp(trueProfile, otp, verificationCallback)
                result.success(null)
            }

            VERIFY_MISSED_CALL -> {
                val instance = TcSdk.getInstance()
                    ?: return result.error("UNAVAILABLE", "SDK not initialized.", null)
                val firstName =
                    call.argument<String>(Constants.FIRST_NAME)?.takeUnless(String::isBlank)
                        ?: return result.error("Invalid name", "Can't be null or empty", null)
                val lastName = call.argument<String>(Constants.LAST_NAME) ?: ""
                val trueProfile = TrueProfile.Builder(firstName, lastName).build()
                instance.verifyMissedCall(trueProfile, verificationCallback)
                result.success(null)
            }

            else -> {
                result.notImplemented()
            }
        }
    }

    private fun getTcSdkOptions(call: MethodCall): TcSdkOptions? {
        return activity?.let {
            val builder = TcSdkOptions.Builder(it, oAuthCallback)
                .sdkOptions(
                    call.argument<Int>(Constants.SDK_OPTION)
                        ?: TcSdkOptions.OPTION_VERIFY_ONLY_TC_USERS
                )
                .consentHeadingOption(
                    call.argument<Int>(Constants.CONSENT_HEADING_OPTION)
                        ?: TcSdkOptions.SDK_CONSENT_HEADING_LOG_IN_TO
                )
                .loginTextPrefix(
                    call.argument<Int>(Constants.LOGIN_TEXT_PRE)
                        ?: TcSdkOptions.LOGIN_TEXT_PREFIX_TO_GET_STARTED
                )
                .footerType(
                    call.argument<Int>(Constants.FOOTER_TYPE)
                        ?: TcSdkOptions.FOOTER_TYPE_ANOTHER_MOBILE_NO
                )
                .ctaText(
                    call.argument<Int>(Constants.CTA_TEXT_PRE) ?: TcSdkOptions.CTA_TEXT_PROCEED
                )
                .buttonShapeOptions(
                    call.argument<Int>(Constants.BTN_SHAPE) ?: TcSdkOptions.BUTTON_SHAPE_ROUNDED
                )
                .buttonColor(call.argument<Long>(Constants.BTN_CLR)?.toInt() ?: 0)
                .buttonTextColor(call.argument<Long>(Constants.BTN_TXT_CLR)?.toInt() ?: 0)
                .consentMode(
                    call.argument<Int>(Constants.CONSENT_MODE)
                        ?: TcSdkOptions.CONSENT_MODE_BOTTOMSHEET
                )

            call.argument<Int>(Constants.DISMISS_OPTION)?.let { dismissOption ->
                builder.dismissOptions(dismissOption)
            }
            builder.build()
        }
    }

    private val oAuthCallback: TcOAuthCallback = object : TcOAuthCallback {
        override fun onSuccess(tcOAuthData: TcOAuthData) {
            mainHandler.post {
                eventSink?.success(
                    mapOf(
                        Constants.RESULT to Constants.SUCCESS,
                        Constants.DATA to gson.toJson(tcOAuthData)
                    )
                )
            }
        }

        override fun onFailure(tcOAuthError: TcOAuthError) {
            mainHandler.post {
                eventSink?.success(
                    mapOf(
                        Constants.RESULT to Constants.FAILURE,
                        Constants.DATA to gson.toJson(tcOAuthError)
                    )
                )
            }
        }

        override fun onVerificationRequired(tcOAuthError: TcOAuthError?) {
            mainHandler.post {
                eventSink?.success(
                    mapOf(
                        Constants.RESULT to Constants.VERIFICATION,
                        Constants.DATA to gson.toJson(tcOAuthError)
                    )
                )
            }
        }
    }

    private val verificationCallback: VerificationCallback = object : VerificationCallback {
        override fun onRequestSuccess(requestCode: Int, bundle: VerificationDataBundle?) {
            val payload: Map<String, String> = when (requestCode) {
                VerificationCallback.TYPE_MISSED_CALL_INITIATED -> mapOf(
                    Constants.RESULT to Constants.MISSED_CALL_INITIATED,
                    Constants.DATA to gson.toJson(
                        CallbackData(
                            ttl = bundle?.getString(VerificationDataBundle.KEY_TTL),
                            requestNonce = bundle?.getString(VerificationDataBundle.KEY_REQUEST_NONCE)
                        )
                    )
                )

                VerificationCallback.TYPE_MISSED_CALL_RECEIVED -> mapOf(
                    Constants.RESULT to Constants.MISSED_CALL_RECEIVED
                )

                VerificationCallback.TYPE_OTP_INITIATED -> mapOf(
                    Constants.RESULT to Constants.OTP_INITIATED,
                    Constants.DATA to gson.toJson(
                        CallbackData(
                            ttl = bundle?.getString(VerificationDataBundle.KEY_TTL),
                            requestNonce = bundle?.getString(VerificationDataBundle.KEY_REQUEST_NONCE)
                        )
                    )
                )

                VerificationCallback.TYPE_OTP_RECEIVED -> mapOf(
                    Constants.RESULT to Constants.OTP_RECEIVED,
                    Constants.DATA to gson.toJson(
                        CallbackData(otp = bundle?.getString(VerificationDataBundle.KEY_OTP))
                    )
                )

                VerificationCallback.TYPE_IM_OTP_INITIATED -> mapOf(
                    Constants.RESULT to Constants.IM_OTP_INITIATED,
                    Constants.DATA to gson.toJson(
                        CallbackData(
                            ttl = bundle?.getString(VerificationDataBundle.KEY_TTL),
                            requestNonce = bundle?.getString(VerificationDataBundle.KEY_REQUEST_NONCE)
                        )
                    )
                )

                VerificationCallback.TYPE_IM_OTP_RECEIVED -> mapOf(
                    Constants.RESULT to Constants.IM_OTP_RECEIVED,
                    Constants.DATA to gson.toJson(
                        CallbackData(otp = bundle?.getString(VerificationDataBundle.KEY_OTP))
                    )
                )

                VerificationCallback.TYPE_PROFILE_VERIFIED_BEFORE -> mapOf(
                    Constants.RESULT to Constants.VERIFIED_BEFORE,
                    Constants.DATA to gson.toJson(
                        CallbackData(profile = gson.toJson(bundle?.profile))
                    )
                )

                else -> mapOf(
                    Constants.RESULT to Constants.VERIFICATION_COMPLETE,
                    Constants.DATA to gson.toJson(
                        CallbackData(
                            accessToken = bundle?.getString(VerificationDataBundle.KEY_ACCESS_TOKEN),
                            requestNonce = bundle?.getString(VerificationDataBundle.KEY_REQUEST_NONCE)
                        )
                    )
                )
            }
            mainHandler.post { eventSink?.success(payload) }
        }

        override fun onRequestFailure(callbackType: Int, trueException: TrueException) {
            val payload = mapOf(
                Constants.RESULT to Constants.EXCEPTION,
                Constants.DATA to gson.toJson(trueException)
            )
            mainHandler.post { eventSink?.success(payload) }
        }
    }

    override fun onListen(arguments: Any?, eventSink: EventChannel.EventSink?) {
        this.eventSink = eventSink
    }

    override fun onCancel(arguments: Any?) {
        eventSink = null
    }

    override fun onDetachedFromEngine(@NonNull binding: FlutterPlugin.FlutterPluginBinding) {
        cleanUp()
    }

    override fun onAttachedToActivity(binding: ActivityPluginBinding) {
        if (binding.activity is FragmentActivity) {
            this.binding = binding
            this.activity = binding.activity as FragmentActivity

            activity?.let {
                launcher = it.registerForActivityResult(
                    ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    // TcSdk.getInstance() throws RuntimeException (not null) if init() was
                    // never called. This can happen when Android delivers a pending activity
                    // result during onStart before Flutter has called initializeSDK — e.g.
                    // after a process restart or cold launch following an OAuth redirect.
                    try {
                        TcSdk.getInstance()
                            ?.onActivityResultObtained(it, result.resultCode, result.data)
                    } catch (e: RuntimeException) {
                        android.util.Log.w(
                            TAG,
                            "Activity result received before TcSdk was initialized — ignoring. ${e.message}"
                        )
                    }
                }
            }
        } else {
            android.util.Log.w(
                TAG,
                "Activity is not a FragmentActivity. Truecaller SDK requires FragmentActivity" +
                        " to function properly. Plugin will not be initialized."
            )
        }
    }

    override fun onReattachedToActivityForConfigChanges(binding: ActivityPluginBinding) {
        onAttachedToActivity(binding)
    }

    override fun onDetachedFromActivity() {
        cleanUp()
    }

    override fun onDetachedFromActivityForConfigChanges() {
        // Do not call cleanUp() here — that would destroy the SDK on every rotation.
        // The activity is being recreated; onReattachedToActivityForConfigChanges will follow.
        launcher = null
        binding = null
        activity = null
    }

    private fun cleanUp() {
        TcSdk.clear()
        launcher = null
        binding = null
        activity = null
        methodChannel?.setMethodCallHandler(null)
        methodChannel = null
        eventChannel?.setStreamHandler(null)
        eventChannel = null
        eventSink = null
    }
}
