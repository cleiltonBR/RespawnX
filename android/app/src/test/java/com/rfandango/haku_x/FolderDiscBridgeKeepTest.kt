package com.rfandango.haku_x

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Modifier

/**
 * Regressão do jogo em pasta que não abria (2026-12-18): openDocument só é
 * chamado pelo código nativo, pelo nome (GetMethodID), então o R8 — ligado
 * também no debug — o removia como método morto e todo default.xbe de pasta
 * falhava ao abrir. Este teste não prova o shrink (roda sem R8); ele trava
 * o par que o impede: a assinatura que o nativo procura e a regra keep
 * exata em proguard-rules.pro. Se um dos dois mudar sem o outro, falha aqui
 * em vez de falhar no aparelho.
 */
class FolderDiscBridgeKeepTest {

  @Test
  fun assinaturaQueONativoProcura() {
    val metodo = FolderDiscBridge::class.java.getMethod("openDocument", String::class.java)
    assertEquals(Int::class.javaPrimitiveType, metodo.returnType)
    assertTrue(Modifier.isPublic(metodo.modifiers))
    assertTrue(!Modifier.isStatic(metodo.modifiers))
  }

  @Test
  fun regraKeepDoR8PresenteComAssinaturaExata() {
    val regras = arquivoDeRegras().readText().replace(Regex("\\s+"), " ")
    assertTrue(
      "proguard-rules.pro precisa manter FolderDiscBridge.openDocument: " +
        "sem isso o R8 remove o método chamado só via JNI",
      regras.contains(
        "-keep class com.rfandango.haku_x.FolderDiscBridge { " +
          "public int openDocument(java.lang.String); }"
      ),
    )
  }

  /** proguard-rules.pro do módulo app, subindo a partir da pasta de trabalho do teste. */
  private fun arquivoDeRegras(): File {
    var dir: File? = File(System.getProperty("user.dir")).absoluteFile
    while (dir != null) {
      for (candidato in listOf(File(dir, "proguard-rules.pro"), File(dir, "app/proguard-rules.pro"))) {
        if (candidato.isFile) return candidato
      }
      dir = dir.parentFile
    }
    throw AssertionError("proguard-rules.pro não encontrado a partir de ${System.getProperty("user.dir")}")
  }
}
