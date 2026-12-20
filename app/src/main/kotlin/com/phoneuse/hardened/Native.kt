package com.phoneuse.hardened

internal object Native {
    init { System.loadLibrary("phoneuse") }
    external fun dispatch(input: ByteArray): ByteArray
}
