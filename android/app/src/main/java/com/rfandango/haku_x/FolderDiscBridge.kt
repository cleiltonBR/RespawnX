package com.rfandango.haku_x

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.Keep

/**
 * A ponte do jogo em pasta: o núcleo (nativeRegisterFolderDiscBridge) chama
 * openDocument com a URI de um arquivo do manifesto e recebe um descritor
 * solto (detachFd), que passa a ser dele. Registrada antes de o núcleo
 * rodar; as chamadas vêm das threads do núcleo, nunca lançam exceção para
 * ele — falha é -1, e o núcleo diz o erro.
 */
object FolderDiscBridge {
  private const val TAG = "RespawnX-library"

  @Volatile
  private var appContext: Context? = null

  /** Guarda o contexto da aplicação (o núcleo chama de outra thread, sem activity). */
  fun init(context: Context) {
    appContext = context.applicationContext
  }

  /**
   * Abre o documento para leitura: o fd solto, ou -1 se não der.
   *
   * Só o código nativo chama este método, pelo nome e pela assinatura
   * (GetMethodID). O @Keep e a regra em proguard-rules.pro impedem o R8 de
   * removê-lo por não ver nenhum chamador Java — sem isso, todo jogo em
   * pasta falha ao abrir o default.xbe.
   */
  @Keep
  fun openDocument(uri: String): Int {
    val context = appContext ?: run {
      Log.e(TAG, "ponte da pasta: sem contexto para abrir um arquivo do jogo")
      return -1
    }
    return try {
      val pfd = context.contentResolver.openFileDescriptor(Uri.parse(uri), "r")
      if (pfd == null) {
        Log.e(TAG, "ponte da pasta: um arquivo do jogo não pôde ser aberto")
        -1
      } else {
        pfd.detachFd()
      }
    } catch (e: Exception) {
      // Sem a URI no registro: ela carrega o caminho pessoal do usuário.
      Log.e(TAG, "ponte da pasta: falha ao abrir um arquivo do jogo (${e.javaClass.simpleName})")
      -1
    }
  }
}
