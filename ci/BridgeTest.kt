package com.phoneuse.hardened

// Exercise the actual JNI symbol and byte conversion without Android, keys or network.
private fun send(request: String) = String(Native.dispatch(request.toByteArray()), Charsets.UTF_8)
private fun expect(request: String, fragment: String) = check(fragment in send(request)) { "Expected $fragment" }

fun main() {
    expect("invalid input", "Invalid command")
    expect("""{"op":"Start","now":1,"plan":{"route":"OPENAI","mode":0,"draft":"Hello 😀"}}""", """"run":1""")
    expect("""{"op":"Prepare","run":1,"now":2}""", "Hello 😀")
    expect("""{"op":"Begin","run":1,"route":"OPENAI","time":123}""", "{}")
    expect("""{"op":"List","query":"HELLO"}""", "Sending")
    expect("""{"op":"Finish","run":1,"code":200,"body":"{\"choices\":[{\"message\":{\"content\":\"café\"}}]}"}""", "café")
    expect("""{"op":"List","query":"CAFÉ"}""", "Received")
    expect("""{"op":"Detail","id":2}""", "Hello 😀")
    expect("""{"op":"Clear"}""", "{}")
    expect("""{"op":"List","query":""}""", """"items":[]""")
    println("Kotlin/JNI request and history checks passed")
}
