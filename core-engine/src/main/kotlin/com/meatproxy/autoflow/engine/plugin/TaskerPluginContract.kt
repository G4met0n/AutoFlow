package com.meatproxy.autoflow.engine.plugin

/**
 * Exact Locale / Tasker third-party plugin intent actions, extras, and result codes.
 */
object TaskerPluginContract {
    // Locale standard actions
    const val ACTION_EDIT_SETTING = "com.twofortyfouram.locale.intent.action.EDIT_SETTING"
    const val ACTION_FIRE_SETTING = "com.twofortyfouram.locale.intent.action.FIRE_SETTING"
    const val ACTION_EDIT_CONDITION = "com.twofortyfouram.locale.intent.action.EDIT_CONDITION"
    const val ACTION_QUERY_CONDITION = "com.twofortyfouram.locale.intent.action.QUERY_CONDITION"
    const val ACTION_REQUEST_QUERY = "com.twofortyfouram.locale.intent.action.REQUEST_QUERY"

    // Locale standard extras
    const val EXTRA_BUNDLE = "com.twofortyfouram.locale.intent.extra.BUNDLE"
    const val EXTRA_STRING_BLURB = "com.twofortyfouram.locale.intent.extra.BLURB"
    const val EXTRA_STRING_ACTIVITY_CLASS_NAME = "com.twofortyfouram.locale.intent.extra.ACTIVITY"

    // Locale condition result codes
    const val RESULT_CONDITION_SATISFIED = 16
    const val RESULT_CONDITION_UNSATISFIED = 17
    const val RESULT_CONDITION_UNKNOWN = 18

    // Tasker extensions
    const val ACTION_EDIT_EVENT = "net.dinglisch.android.tasker.ACTION_EDIT_EVENT"
    const val EXTRA_REQUEST_TIMEOUT = "net.dinglisch.android.tasker.extras.REQUEST_TIMEOUT"
    const val EXTRA_VARIABLE_REPLACE_KEYS = "net.dinglisch.android.tasker.extras.VARIABLE_REPLACE_KEYS"
    const val EXTRA_RELEVANT_VARIABLES = "net.dinglisch.android.tasker.extras.RELEVANT_VARIABLES"
    const val EXTRA_VARS_BUNDLE = "net.dinglisch.android.tasker.extras.VARIABLES"
    const val EXTRA_PASS_THROUGH_MESSAGE_ID = "net.dinglisch.android.tasker.extras.PASS_THROUGH_MESSAGE_ID"
    const val EXTRA_RESULT_CALLBACK = "net.dinglisch.android.tasker.extras.COMPLETION_INTENT"
    const val EXTRA_VAR_ERROR_CODE = "err"
    const val EXTRA_VAR_ERROR_MESSAGE = "errmsg"
    const val EXTRA_EVENT_PASS_THROUGH_DATA = "net.dinglisch.android.tasker.extras.PASS_THROUGH_DATA"

    // Tasker async setting completion result code
    const val RESULT_CODE_OK = -1
    const val RESULT_CODE_PENDING = 1
    const val RESULT_CODE_FAILED = 2
    const val RESULT_CODE_FAILED_PLUGIN_FIRST = 3

    const val MAX_BUNDLE_BYTES = 512 * 1024
}
