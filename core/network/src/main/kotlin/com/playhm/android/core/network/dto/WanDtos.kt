package com.playhm.android.core.network.dto

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Defensive DTO schemas & serializers
 * (1:1 parity with `next-play-hm/src/lib/wan/types.ts`).
 *
 * Critical fields (`id`, `title`, `link`) remain strict; non-critical fields fall back
 * gracefully (`""`, `0`, `false`, `emptyList()`) even if upstream sends null or stringified numbers
 * (e.g. `rank: "3"`).
 */

object LooseStringSerializer : KSerializer<String> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("LooseString", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): String {
        val jsonDecoder = decoder as? JsonDecoder ?: return runCatching { decoder.decodeString() }.getOrDefault("")
        val element = jsonDecoder.decodeJsonElement()
        return when (element) {
            is JsonNull -> ""
            is JsonPrimitive -> if (element.isString) element.content else element.content
            else -> ""
        }
    }

    override fun serialize(encoder: Encoder, value: String) {
        encoder.encodeString(value)
    }
}

object LooseIntSerializer : KSerializer<Int> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("LooseInt", PrimitiveKind.INT)

    override fun deserialize(decoder: Decoder): Int {
        val jsonDecoder = decoder as? JsonDecoder ?: return runCatching { decoder.decodeInt() }.getOrDefault(0)
        val element = jsonDecoder.decodeJsonElement()
        val primitive = element as? JsonPrimitive ?: return 0
        return primitive.intOrNull
            ?: primitive.content.trim().toDoubleOrNull()?.toInt()
            ?: 0
    }

    override fun serialize(encoder: Encoder, value: Int) {
        encoder.encodeInt(value)
    }
}

object LooseLongSerializer : KSerializer<Long> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("LooseLong", PrimitiveKind.LONG)

    override fun deserialize(decoder: Decoder): Long {
        val jsonDecoder = decoder as? JsonDecoder ?: return runCatching { decoder.decodeLong() }.getOrDefault(0L)
        val element = jsonDecoder.decodeJsonElement()
        val primitive = element as? JsonPrimitive ?: return 0L
        return primitive.longOrNull
            ?: primitive.doubleOrNull?.toLong()
            ?: primitive.content.trim().toDoubleOrNull()?.toLong()
            ?: 0L
    }

    override fun serialize(encoder: Encoder, value: Long) {
        encoder.encodeLong(value)
    }
}

object LooseBooleanSerializer : KSerializer<Boolean> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("LooseBoolean", PrimitiveKind.BOOLEAN)

    override fun deserialize(decoder: Decoder): Boolean {
        val jsonDecoder = decoder as? JsonDecoder ?: return runCatching { decoder.decodeBoolean() }.getOrDefault(false)
        val element = jsonDecoder.decodeJsonElement()
        val primitive = element as? JsonPrimitive ?: return false
        return primitive.booleanOrNull ?: false
    }

    override fun serialize(encoder: Encoder, value: Boolean) {
        encoder.encodeBoolean(value)
    }
}

@Serializable
data class WanEnvelopeDto(
    val errorCode: Int,
    @Serializable(with = LooseStringSerializer::class)
    val errorMsg: String = "",
    val data: JsonElement? = null,
)

@Serializable
data class ArticleDto(
    val id: Long,
    val title: String,
    @Serializable(with = LooseStringSerializer::class)
    val author: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val shareUser: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val superChapterName: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val chapterName: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val niceDate: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val desc: String = "",
    val link: String,
    @Serializable(with = LooseBooleanSerializer::class)
    val collect: Boolean = false,
)

@Serializable
data class ArticlePageDto(
    @Serializable(with = LooseIntSerializer::class)
    val curPage: Int = 0,
    @Serializable(with = LooseBooleanSerializer::class)
    val over: Boolean = false,
    @Serializable(with = LooseIntSerializer::class)
    val pageCount: Int = 0,
    @Serializable(with = LooseIntSerializer::class)
    val total: Int = 0,
    val datas: List<ArticleDto> = emptyList(),
)

@Serializable
data class CollectArticleDto(
    val id: Long,
    val title: String,
    @Serializable(with = LooseStringSerializer::class)
    val author: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val shareUser: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val superChapterName: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val chapterName: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val niceDate: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val desc: String = "",
    val link: String,
    @Serializable(with = LooseLongSerializer::class)
    val originId: Long = -1L,
)

@Serializable
data class CollectPageDto(
    @Serializable(with = LooseIntSerializer::class)
    val curPage: Int = 0,
    @Serializable(with = LooseBooleanSerializer::class)
    val over: Boolean = false,
    @Serializable(with = LooseIntSerializer::class)
    val pageCount: Int = 0,
    @Serializable(with = LooseIntSerializer::class)
    val total: Int = 0,
    val datas: List<CollectArticleDto> = emptyList(),
)

@Serializable
data class MySharePageDto(
    val shareArticles: ArticlePageDto,
)

@Serializable
data class BannerDto(
    val id: Long,
    @Serializable(with = LooseStringSerializer::class)
    val title: String = "",
    val imagePath: String,
    @Serializable(with = LooseStringSerializer::class)
    val url: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val desc: String = "",
)

@Serializable
data class ProjectTabDto(
    val id: Long,
    val name: String,
)

@Serializable
data class ProjectDto(
    val id: Long,
    val title: String,
    @Serializable(with = LooseStringSerializer::class)
    val desc: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val envelopePic: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val author: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val shareUser: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val niceDate: String = "",
    val link: String,
)

@Serializable
data class ProjectPageDto(
    @Serializable(with = LooseIntSerializer::class)
    val curPage: Int = 0,
    @Serializable(with = LooseBooleanSerializer::class)
    val over: Boolean = false,
    @Serializable(with = LooseIntSerializer::class)
    val total: Int = 0,
    val datas: List<ProjectDto> = emptyList(),
)

@Serializable
data class TreeDto(
    val id: Long,
    val name: String,
    @Serializable(with = SafeTreeChildrenSerializer::class)
    val children: List<TreeDto> = emptyList(),
)

object SafeTreeChildrenSerializer : KSerializer<List<TreeDto>> {
    private val delegate = ListSerializer(TreeDto.serializer())
    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun deserialize(decoder: Decoder): List<TreeDto> {
        val jsonDecoder = decoder as? JsonDecoder ?: return runCatching { delegate.deserialize(decoder) }.getOrDefault(emptyList())
        val element = jsonDecoder.decodeJsonElement()
        val array = element as? JsonArray ?: return emptyList()
        return array.mapNotNull { item ->
            runCatching { jsonDecoder.json.decodeFromJsonElement(TreeDto.serializer(), item) }.getOrNull()
        }
    }

    override fun serialize(encoder: Encoder, value: List<TreeDto>) {
        delegate.serialize(encoder, value)
    }
}

@Serializable
data class WxChapterDto(
    val id: Long,
    val name: String,
)

@Serializable
data class UserDto(
    val id: Long,
    val username: String,
    @Serializable(with = LooseStringSerializer::class)
    val nickname: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val email: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val icon: String = "",
    @Serializable(with = LooseIntSerializer::class)
    val coinCount: Int = 0,
)

@Serializable
data class CoinInfoDto(
    @Serializable(with = LooseIntSerializer::class)
    val coinCount: Int = 0,
    @Serializable(with = LooseIntSerializer::class)
    val level: Int = 0,
    @Serializable(with = LooseIntSerializer::class)
    val rank: Int = 0,
    @Serializable(with = LooseLongSerializer::class)
    val userId: Long = 0L,
    @Serializable(with = LooseStringSerializer::class)
    val username: String = "",
)

@Serializable
data class UserInfoPageDto(
    val coinInfo: CoinInfoDto? = null,
    val userInfo: UserDto? = null,
)

@Serializable
data class CoinRecordDto(
    @Serializable(with = LooseLongSerializer::class)
    val id: Long = 0L,
    @Serializable(with = LooseIntSerializer::class)
    val coinCount: Int = 0,
    @Serializable(with = LooseLongSerializer::class)
    val date: Long = 0L,
    @Serializable(with = LooseStringSerializer::class)
    val desc: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val reason: String = "",
    @Serializable(with = LooseIntSerializer::class)
    val type: Int = 0,
    @Serializable(with = LooseLongSerializer::class)
    val userId: Long = 0L,
    @Serializable(with = LooseStringSerializer::class)
    val userName: String = "",
)

@Serializable
data class CoinPageDto(
    @Serializable(with = LooseIntSerializer::class)
    val curPage: Int = 0,
    @Serializable(with = LooseBooleanSerializer::class)
    val over: Boolean = false,
    @Serializable(with = LooseIntSerializer::class)
    val pageCount: Int = 0,
    @Serializable(with = LooseIntSerializer::class)
    val total: Int = 0,
    val datas: List<CoinRecordDto> = emptyList(),
)

@Serializable
data class CoinRankEntryDto(
    @Serializable(with = LooseLongSerializer::class)
    val userId: Long = 0L,
    @Serializable(with = LooseStringSerializer::class)
    val username: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val nickname: String = "",
    @Serializable(with = LooseIntSerializer::class)
    val rank: Int = 0,
    @Serializable(with = LooseIntSerializer::class)
    val coinCount: Int = 0,
    @Serializable(with = LooseIntSerializer::class)
    val level: Int = 0,
)

@Serializable
data class CoinRankPageDto(
    @Serializable(with = LooseIntSerializer::class)
    val curPage: Int = 0,
    @Serializable(with = LooseBooleanSerializer::class)
    val over: Boolean = false,
    @Serializable(with = LooseIntSerializer::class)
    val pageCount: Int = 0,
    @Serializable(with = LooseIntSerializer::class)
    val total: Int = 0,
    val datas: List<CoinRankEntryDto> = emptyList(),
)

@Serializable
data class HttpBinEchoDto(
    @Serializable(with = LooseStringSerializer::class)
    val url: String = "",
    @Serializable(with = LooseStringSerializer::class)
    val origin: String = "",
)
