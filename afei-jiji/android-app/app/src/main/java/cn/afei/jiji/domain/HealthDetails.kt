package cn.afei.jiji.domain

import cn.afei.jiji.data.local.Profile
import java.time.LocalDate
import java.time.MonthDay

/** Known precision is preserved; a reported age never manufactures a birthday. */
object HealthDetails {
    fun validate(profile: Profile, today: LocalDate) {
        profile.birthday?.let { require(LocalDate.parse(it) <= today) { "出生日期不能在未来" } }
        require(profile.birthYear == null || profile.birthYear in 1900..today.year) { "出生年份不正确" }
        require(profile.birthMonth == null || profile.birthMonth in 1..12) { "出生月份不正确" }
        require(profile.birthDay == null || profile.birthDay in 1..31) { "出生日期不正确" }
        if (profile.birthMonth != null && profile.birthDay != null) MonthDay.of(profile.birthMonth, profile.birthDay)
        if (profile.birthYear != null && profile.birthMonth != null && profile.birthDay != null)
            require(LocalDate.of(profile.birthYear, profile.birthMonth, profile.birthDay) <= today) { "出生日期不能在未来" }
        require(profile.reportedAge == null || profile.reportedAge in 0..130) { "年龄应为0至130岁" }
        require((profile.reportedAge == null) == (profile.ageAsOf == null)) { "年龄需要同时保留提供日期" }
        profile.ageAsOf?.let { require(LocalDate.parse(it) <= today) { "年龄提供日期不能在未来" } }
    }

    fun ageLabel(profile: Profile, today: LocalDate): String = profile.birthday?.let {
        "${age(LocalDate.parse(it), today)} 岁"
    } ?: profile.reportedAge?.let {
        "$it 岁（${profile.ageAsOf} 提供）"
    } ?: profile.birthYear?.let { year ->
        if (profile.birthMonth != null && profile.birthDay != null) "${age(LocalDate.of(year, profile.birthMonth, profile.birthDay), today)} 岁"
        else "出生于 $year 年"
    } ?: "年龄未填写"

    fun birthdayLabel(profile: Profile): String = profile.birthday ?: listOfNotNull(
        profile.birthYear?.let { "${it}年" }, profile.birthMonth?.let { "${it}月" }, profile.birthDay?.let { "${it}日" }
    ).joinToString("").ifBlank { "未提供" }
}
