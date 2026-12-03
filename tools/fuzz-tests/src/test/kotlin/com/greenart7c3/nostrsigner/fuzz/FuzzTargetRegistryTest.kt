package com.greenart7c3.nostrsigner.fuzz

import com.code_intelligence.jazzer.junit.FuzzTest
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class FuzzTargetRegistryTest {
    @Test
    fun `every @FuzzTest method is registered in tools fuzz-tests build gradle kts`() {
        val registered = System.getProperty("amber.fuzzTargets")
            .orEmpty()
            .split(',')
            .filter { it.isNotBlank() }
            .toSet()
        assertFalse(registered.isEmpty())

        val classesRoot = File(this::class.java.protectionDomain.codeSource.location.toURI())
        val packageDir = File(classesRoot, "com/greenart7c3/nostrsigner/fuzz")
        val discovered = packageDir.walkTopDown()
            .filter { it.isFile && it.extension == "class" && '$' !in it.name }
            .flatMap { classFile ->
                val className = classFile.relativeTo(classesRoot)
                    .path
                    .removeSuffix(".class")
                    .replace(File.separatorChar, '.')
                Class.forName(className)
                    .declaredMethods
                    .asSequence()
                    .filter { it.isAnnotationPresent(FuzzTest::class.java) }
                    .map { "$className.${it.name}" }
            }
            .toSet()

        assertEquals(discovered, registered)
    }
}
