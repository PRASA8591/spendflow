package com.example.data.model

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Thread-safe cached date formatters to eliminate per-frame SimpleDateFormat allocations
 * inside LazyColumn items and chart computations.
 */
object DateFormatters {
    private val dateShortHolder = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
    }
    private val dateTimeShortHolder = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
    }
    private val dateTimeFullHolder = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault())
    }
    private val datePickerHolder = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("EEE, MMM d, yyyy", Locale.getDefault())
    }
    private val dayOfWeekHolder = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("EEE", Locale.getDefault())
    }
    private val monthDayHolder = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("MMM d", Locale.getDefault())
    }
    private val monthShortHolder = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("MMM", Locale.getDefault())
    }
    private val dateTimeBulletHolder = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("MMM d, yyyy • HH:mm", Locale.getDefault())
    }

    fun formatDateShort(millis: Long): String = dateShortHolder.get()!!.format(Date(millis))
    fun formatDateTimeShort(millis: Long): String = dateTimeShortHolder.get()!!.format(Date(millis))
    fun formatDateTimeFull(millis: Long): String = dateTimeFullHolder.get()!!.format(Date(millis))
    fun formatDatePicker(millis: Long): String = datePickerHolder.get()!!.format(Date(millis))
    fun formatDayOfWeek(millis: Long): String = dayOfWeekHolder.get()!!.format(Date(millis))
    fun formatMonthDay(millis: Long): String = monthDayHolder.get()!!.format(Date(millis))
    fun formatMonthShort(millis: Long): String = monthShortHolder.get()!!.format(Date(millis))
    fun formatDateTimeBullet(millis: Long): String = dateTimeBulletHolder.get()!!.format(Date(millis))
}
