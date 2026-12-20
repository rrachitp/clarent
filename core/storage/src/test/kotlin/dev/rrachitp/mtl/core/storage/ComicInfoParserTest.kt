package dev.rrachitp.mtl.core.storage

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.fixtures.FakeMihonLibrary
import dev.rrachitp.mtl.core.storage.comicinfo.ComicInfoParser
import org.junit.Test

/** M03.comicinfo: Mihon's ComicInfo.xml is read; hostile XML is never expanded. */
class ComicInfoParserTest {
    @Test
    fun readsTheFieldsMihonWrites() {
        val info = ComicInfoParser.parse(FakeMihonLibrary.comicInfo("Series 01", 12).toByteArray())!!
        assertThat(info.series).isEqualTo("Series 01")
        assertThat(info.title).isEqualTo("Chapter 12")
        assertThat(info.number).isEqualTo("12")
        assertThat(info.translator).isEqualTo(FakeMihonLibrary.SCANLATOR)
        assertThat(info.manga).isEqualTo("YesAndRightToLeft")
    }

    @Test
    fun entitiesCdataNamespacesAndNestedPages() {
        val xml =
            """<?xml version="1.0"?><!-- c --><ComicInfo><Title>A &amp; B &#x4E2D;&#25991;</Title>
            <Summary><![CDATA[<b>bold</b>]]></Summary><Pages><Page Image="0" Type="FrontCover"/><Page Image="1">x</Page></Pages>
            <ty:PublishingStatusTachiyomi xmlns:ty="http://www.w3.org/2001/XMLSchema">Ongoing</ty:PublishingStatusTachiyomi>
            <PageCount>24</PageCount><Genre/></ComicInfo>"""
        val info = ComicInfoParser.parse(xml.toByteArray())!!
        assertThat(info.title).isEqualTo("A & B 中文")
        assertThat(info.summary).isEqualTo("<b>bold</b>")
        assertThat(info.pageCount).isEqualTo(24)
        assertThat(info.genre).isNull()
    }

    @Test
    fun externalAndRecursiveEntitiesAreNeverExpanded() {
        val xxe =
            """<?xml version="1.0"?><!DOCTYPE ComicInfo [<!ENTITY xxe SYSTEM "file:///etc/passwd">
            <!ENTITY a "aaaaaaaaaa"><!ENTITY b "&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;">]>
            <ComicInfo><Title>&xxe;</Title><Summary>&b;&b;&b;</Summary></ComicInfo>"""
        val info = ComicInfoParser.parse(xxe.toByteArray())!!
        assertThat(info.title).isEqualTo("&xxe;")
        assertThat(info.summary).isEqualTo("&b;&b;&b;")
    }

    @Test
    fun notComicInfoOrTooBigOrBrokenGivesNull() {
        assertThat(ComicInfoParser.parse("<html><Title>x</Title></html>".toByteArray())).isNull()
        assertThat(ComicInfoParser.parse(ByteArray(ComicInfoParser.MAX_BYTES + 1))).isNull()
        assertThat(ComicInfoParser.parse("<ComicInfo><Title>unclosed".toByteArray())).isNotNull()
        assertThat(ComicInfoParser.parse("<ComicInfo".toByteArray())).isNull()
        assertThat(ComicInfoParser.parse(ByteArray(0))).isNull()
    }

    @Test
    fun utf16WithBomAndLongFieldsAreCapped() {
        val xml = "\uFEFF<ComicInfo><Title>${"x".repeat(10_000)}</Title></ComicInfo>"
        val info = ComicInfoParser.parse(xml.toByteArray(Charsets.UTF_16LE).let { byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + it.drop(2).toByteArray() })!!
        assertThat(info.title).hasLength(ComicInfoParser.MAX_FIELD_CHARS)
    }
}
