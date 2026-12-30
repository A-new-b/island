package app.island.plus

import kotlinx.serialization.Serializable

/** The provider and model name are public preferences. Only the per-provider vault stores a credential. */
@Serializable
enum class AiProvider(val label: String, val defaultModel: String, val host: String) {
    BAILIAN("百炼", "qwen-flash", "dashscope.aliyuncs.com"),
    DEEPSEEK("DeepSeek", "deepseek-flash", "api.deepseek.com"),
    OPENAI("OpenAI 官方", "gpt-4.1-mini", "api.openai.com"),
    HUOYU("火雨", "gpt-6.3-astra", "sub.huoyuapi.top");

    fun validModel(value: String): Boolean = value.isNotBlank() && value.length <= 96 &&
        value.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9._:-]*")) && !PrivateText.suspect(value) &&
        (this != BAILIAN || value == defaultModel)
}

internal class AiSession(val provider: AiProvider, val model: String, val key: String) {
    override fun toString() = "AiSession(${provider.name})"
}

internal fun IslandState.modelFor(p: AiProvider) =
    models[p.name]?.takeIf(p::validModel) ?: p.defaultModel

internal val IslandState.aiIdentity get() = provider.name + "/" + modelFor(provider)

internal fun IslandState.revokeKnowledge(provider: AiProvider): IslandState {
    val updated = library.shelves.mapValues { (_, s) ->
        if (s.autoProvider.startsWith(provider.name + "/")) s.copy(autoProvider = "", attempted = "") else s
    }
    return if (updated == library.shelves) this else copy(library = library.copy(shelves = updated))
}

internal val IslandState.profileTitle get() = if (auto) "自动学习" else "自己掌舵"
