package com.anas.ai.character

import androidx.annotation.DrawableRes

enum class CharacterType {
    IMAGE_RESOURCE,
    HOLOGRAPHIC_ORB,
    WEB_ANIME,
    CUSTOM_URI
}

data class CharacterProfile(
    val id: String,
    val name: String,
    val title: String,
    val description: String,
    val type: CharacterType,
    @DrawableRes val drawableResId: Int? = null,
    val customUriString: String? = null
)
