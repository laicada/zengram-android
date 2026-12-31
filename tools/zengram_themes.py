#!/usr/bin/env python3
"""Makes Zengram's themes out of Telegram's own night theme.

    python3 tools/zengram_themes.py          writes the themes
    python3 tools/zengram_themes.py --check  only measures the contrast

The colors are the ones of Zengram for desktop: `zengram-black`, `zengram-rain` and the three ZEN themes. A key that
isn't listed below gets its color from the night theme: dark greys become surfaces, middle greys
become secondary text, blues become the accent, other colors (red, green, userpics) stay as they are.
"""
import colorsys
import os
import sys

ASSETS = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'TMessagesProj/src/main/assets')

# bg: windows and chat, over: pressed and raised surfaces, panel: menus and sheets, sub: secondary text,
# acc: colored text and icons, fill: circles and buttons with white on them, sel: selected messages.
THEMES = {
    'zengram_black': dict(
        bg='000000', over='1b1b1b', panel='111111', line='1b1b1b', text='ffffff', sub='828282', acc='c8c8c8',
        fill='4b4b4b', button='373737', msg_in='000000', msg_out='000000', sel_in='232323', sel_out='323232',
        date_in='c8c8c8', date_out='cdcdcd', link_in='4285f4', link_out='4285f4', icon_out='ffffff',
        unread='ffffff', unread_text='000000', muted='828282', service='ff232323'),
    'zen': dict(
        bg='121313', over='1a1b1c', panel='191a1b', line='1c1d1e', text='f5f5f5', sub='7f848a', acc='90adf0',
        fill='6b7da8', button='4a5d8a', msg_in='1a1b1d', msg_out='373f54', sel_in='495c8a', sel_out='495c8a',
        date_in='7a7e82', date_out='9aacd8', link_in='96b2f2', link_out='9ebafa', icon_out='95b3f9',
        unread='5c70a0', unread_text='ffffff', muted='303133', service='d51b1c1d'),
    'zen_obsidian': dict(
        bg='0b0c0c', over='151616', panel='131414', line='161717', text='f5f5f5', sub='7f848a', acc='ccd2e2',
        fill='6a7083', button='565c6d', msg_in='131414', msg_out='272930', sel_in='697083', sel_out='697083',
        date_in='7a7e82', date_out='c8cbd7', link_in='ced4e3', link_out='cdd3e5', icon_out='ced4e3',
        unread='828898', unread_text='ffffff', muted='1e1f1f', service='d5111112'),
    'zen_depth': dict(
        bg='0d1420', over='16202f', panel='131c2b', line='182233', text='f5f5f5', sub='7b8798', acc='84d8fc',
        fill='548fa8', button='427a92', msg_in='141d2d', msg_out='2d456e', sel_in='417a92', sel_out='417a92',
        date_in='7a8698', date_out='92c8e0', link_in='8bdbfd', link_out='99e0ff', icon_out='8fddff',
        unread='548fa8', unread_text='ffffff', muted='203250', service='d5131d2f'),
    'zengram_rain': dict(
        bg='0b0d0f', over='16191c', panel='131619', line='1b1e22', text='e6e9ed', sub='959ba3', acc='cdd4dd',
        fill='5b626b', button='4b525b', msg_in='1a1d20', msg_out='2d3136', sel_in='505b68', sel_out='505b68',
        date_in='8b9096', date_out='b5c0cc', link_in='b8c3cf', link_out='b5c0cd', icon_out='b5c0cd',
        unread='cdd4dd', unread_text='0b0d0f', muted='737b85', service='d50f1113'),
}

# What each key is made of. The part after ":" is the alpha, by default the one of the night theme.
KEYS = {
    'bg': '''windowBackgroundWhite windowBackgroundGray chat_wallpaper actionBarDefault actionBarDefaultArchived
        actionBarActionModeDefault actionBarActionModeDefaultTop avatar_backgroundActionBarBlue
        chat_messagePanelBackground chat_emojiPanelBackground chats_menuBackground chats_menuTopBackgroundCats
        chat_compact_background chat_compact_fadeEdge chat_compact_fadeMiddle iv_background iv_navigationBackground
        chat_topPanelBackground inappPlayerBackground player_background windowBackgroundGrayShadow
        actionBarBrowser''',
    'panel': '''dialogBackground actionBarDefaultSubmenuBackground chat_stickersHintPanel chat_goDownButton
        glass_targetMainTabs glass_targetMainTopPanel key_chat_messagePanelVoiceLockBackground
        undo_background location_actionBackground dialogGiftsBackground''',
    'over': '''graySection dialogBackgroundGray dialogSearchBackground groupcreate_spanBackground
        chat_unreadMessagesStartBackground chats_archivePullDownBackground chats_archivePinBackground
        iv_backgroundGray player_actionBarSelector sharedMedia_linkPlaceholder sharedMedia_photoPlaceholder
        chat_emojiSearchBackground actionBarDefaultArchivedSelector location_actionPressedBackground
        dialog_inlineProgressBackground chat_inFileBackground chat_inLoaderPhoto chat_inLocationBackground
        chat_botKeyboardButtonBackground wallet_comment actionBarDefaultSubmenuSeparator''',
    'line': 'divider dialogGrayLine',
    'text': '''windowBackgroundWhiteBlackText dialogTextBlack chats_name chat_messageTextIn chat_messageTextOut
        glass_tabUnselected pollCreateIcons''',
    'sub': '''windowBackgroundWhiteGrayText7 chat_emojiPanelStickerSetName chat_emojiPanelStickerSetNameIcon
        dialogEmptyImage dialogEmptyText dialog_inlineProgress chat_attachEmptyImage
        chats_message chats_messageArchived chats_message_threeLines chats_date chats_date_bold
        chats_nameMessageArchived chats_nameMessageArchived_threeLines dialogGiftsTabText''',
    'acc': '''chat_messagePanelCursor windowBackgroundWhiteBlueText6 windowBackgroundWhiteBlueButton
        windowBackgroundWhiteBlueIcon telegram_color_text glass_tabSelected glass_tabSelectedText
        featuredStickers_removeButtonText profile_tabSelectedText profile_tabSelectedLine location_actionActiveIcon
        chat_emojiPanelStickerSetNameHighlight chats_menuItemCheck contextProgressOuter1
        chat_emojiPanelNewTrending login_progressOuter chat_outTextSelectionCursor''',
    'fill': '''telegram_color chat_messagePanelSend chat_attachCheckBoxBackground dialogRoundCheckBox dialogFloatingButton
        checkbox checkboxSquareBackground chat_editMediaButton picker_badge
        chat_emojiPanelBadgeBackground avatar_backgroundInProfileBlue files_folderIconBackground
        chats_verifiedBackground profile_verifiedBackground chats_tabUnreadActiveBackground
        chat_recordedVoiceProgress stories_circle_dialog2 chat_inFileBackgroundSelected''',
    'button': '''featuredStickers_addButton featuredStickers_addButton2 dialogTopBackground
        chats_actionBackground chats_archiveBackground avatar_backgroundArchivedHidden windowBackgroundChecked
        chat_messagePanelVoiceBackground chat_recordedVoiceBackground profile_actionBackground
        passport_authorizeBackground returnToCallBackground location_placeLocationBackground
        location_sendLocationBackground chat_inLoader chat_inContactBackground chat_msgIvButtonPrimaryIn
        chat_msgIvButtonPrimaryOut changephoneinfo_image2 contacts_inviteBackground switchTrackBlueThumbChecked''',
    'over_button': '''featuredStickers_addButtonPressed chats_actionPressedBackground profile_actionPressedBackground
        passport_authorizeBackgroundSelected chat_inLoaderSelected chat_msgIvButtonPrimaryInPressed
        chat_msgIvButtonPrimaryOutPressed dialogFloatingButtonPressed chat_recordedVoiceDarkerBackground''',
    'unread': '''chats_unreadCounter chat_goDownButtonCounterBackground topics_unreadCounter
        featuredStickers_unread''',
    'unread_text': 'chats_unreadCounterText chat_goDownButtonCounter chats_mentionIcon',
    'button_out': 'chat_outContactBackground',
    'muted': '''chats_unreadCounterMuted topics_unreadCounterMuted avatar_backgroundArchived
        chats_tabUnreadUnactiveBackground''',
    'msg_in': 'chat_inBubble',
    'msg_out': 'chat_outBubble chat_outBubbleGradient chat_outMediaIcon',
    'sel_in': 'chat_inBubbleSelected',
    'sel_out': 'chat_outBubbleSelected chat_outMediaIconSelected',
    'date_in': '''chat_inTimeText chat_inViews chat_inSentClock chat_inMenu chat_adminText chat_inFileInfoText
        chat_inAudioDurationText chat_inAudioPerfomerText chat_inVenueInfoText chat_inContactPhoneText
        chat_inReplyMediaMessageText chat_compact_inTimeText''',
    'link_in': 'chat_messageLinkIn',
    'link_out': 'chat_messageLinkOut',
    'service': 'chat_serviceBackground:service',
}

# Text of the accent in own messages.
OUT_ACCENT = '''chat_outForwardedNameText chat_outViaBotNameText chat_outReplyNameText chat_outReplyLine chat_outReplyLine2
    chat_outPreviewLine chat_outQuote chat_outSentCheck chat_outSentCheckRead chat_outSentCheckReadSelected
    chat_tagAdmin'''.split()

# Colors that say something by themselves or belong to people: not touched.
KEEP = ('avatar_name', 'avatar_background', 'statisticChart', 'color_', 'premium', 'gift_', 'chat_attachG',
        'stories_circle_live', 'wallet_')


def read_night():
    result = {}
    with open(os.path.join(ASSETS, 'night.attheme')) as f:
        for line in f:
            key, sep, value = line.strip().partition('=')
            if not sep:
                continue
            if value.startswith('#'):
                color = int(value[1:], 16) | (0 if len(value) > 7 else 0xff000000)
            else:
                color = int(value) & 0xffffffff
            result[key] = color
    return result


def rgb(color):
    return (color >> 16) & 255, (color >> 8) & 255, color & 255


def mix(a, b, part):
    return tuple(round(x + (y - x) * part) for x, y in zip(a, b))


def make(name, night):
    palette = {k: rgb(int(v, 16)) for k, v in THEMES[name].items()}
    palette['button_out'] = mix(palette['msg_out'], palette['text'], 0.25)
    palette['selected_text'] = mix(palette['sel_out'], palette['text'], 0.85)
    palette['over_button'] = mix(palette['button'], palette['text'], 0.15)
    service_alpha = int(THEMES[name]['service'][:2], 16)
    explicit = {}
    for role, keys in KEYS.items():
        for key in keys.split():
            key, _, alpha = key.partition(':')
            explicit[key] = (palette[role], service_alpha if alpha else None)
    for key in OUT_ACCENT:
        explicit[key] = (palette['icon_out'], None)

    def convert(key, color):
        r, g, b = rgb(color)
        if key.startswith(KEEP):
            return r, g, b
        top, bottom = max(r, g, b), min(r, g, b)
        hue = colorsys.rgb_to_hsv(r / 255, g / 255, b / 255)[0] * 360
        if top - bottom < 16:
            if top >= 0xa0 or color >> 24 != 255:
                return (r, g, b) if top < 0xf0 else palette['text'] if color >> 24 == 255 and top != 255 else (r, g, b)
            if top <= 0x2a:
                return palette['bg']
            if top <= 0x64:  # unchecked boxes, lines of fields, tracks
                return mix(palette['bg'], palette['sub'], top / 0x7d)
            return mix(palette['bg'], palette['sub'], min(1.0, top / 0x7d))
        if not 185 <= hue <= 285:
            return r, g, b
        if key.startswith(('chat_out', 'chat_in')) and 'Selected' in key:
            return palette['selected_text']
        if key.startswith('chat_out'):
            return palette['date_out']
        return palette['acc']

    result = {}
    for key, color in night.items():
        value = explicit[key][0] if key in explicit else convert(key, color)
        alpha = color >> 24
        if key in explicit and explicit[key][1] is not None:
            alpha = explicit[key][1]
        result[key] = (alpha << 24) | (value[0] << 16) | (value[1] << 8) | value[2]
    for key, (value, alpha) in explicit.items():
        if key not in result:
            result[key] = 0xff000000 | (value[0] << 16) | (value[1] << 8) | value[2]
    # Keys the night theme leaves to its accents and to the light defaults.
    text = palette['text']
    white = (text[0] << 16) | (text[1] << 8) | text[2]
    result['chat_outReactionButtonBackground'] = 0x33000000 | white
    result['chat_outReactionButtonText'] = 0xff000000 | white
    result['chat_outReactionButtonTextSelected'] = 0xffffffff
    for side in 'in', 'out':
        for key in ('ArticleCodeBackground', 'ArticleCodeScrollbarBackground', 'TableBackground', 'CodeBackground'):
            result[f'chat_{side}{key}'] = 0x14ffffff
        for key in ('ArticleCodeScrollbar', 'TableBorder', 'Divider', 'ArticleDetailsLine'):
            result[f'chat_{side}{key}'] = 0x26ffffff
        result[f'chat_{side}ArticleDetailsArrow'] = 0x80ffffff
    for side in 'In', 'Out':
        for kind in 'Default', 'Danger', 'Success', 'DefaultInline':
            result[f'chat_msgIvButton{kind}{side}'] = 0x1fffffff
            result[f'chat_msgIvButton{kind}{side}Pressed'] = 0x33ffffff
        result[f'chat_msgIvButtonDefault{side}Text'] = 0xff000000 | white
        result[f'chat_msgIvButtonDefaultInline{side}Text'] = 0xff000000 | white
        result[f'chat_msgIvButtonDanger{side}Text'] = 0xffff6d6d
        result[f'chat_msgIvButtonSuccess{side}Text'] = 0xff78ff7b
    if name == 'zengram_black':  # "own" and "other" differ by the side only, as on desktop
        result['chat_outBubbleShadow'] = result['chat_inBubbleShadow'] = 0
    return result


def contrast(a, b):
    def light(color):
        parts = [x / 255 for x in rgb(color)]
        parts = [x / 12.92 if x <= 0.03928 else ((x + 0.055) / 1.055) ** 2.4 for x in parts]
        return 0.2126 * parts[0] + 0.7152 * parts[1] + 0.0722 * parts[2]
    x, y = sorted((light(a), light(b)), reverse=True)
    return (x + 0.05) / (y + 0.05)


PAIRS = '''windowBackgroundWhiteBlackText/windowBackgroundWhite windowBackgroundWhiteBlueText/windowBackgroundWhite
    windowBackgroundWhiteGrayText2/windowBackgroundWhite windowBackgroundWhiteGrayText4/windowBackgroundGray
    windowBackgroundWhiteBlueHeader/windowBackgroundWhite windowBackgroundWhiteValueText/windowBackgroundWhite
    chats_message/windowBackgroundWhite chats_date/windowBackgroundWhite chats_actionMessage/windowBackgroundWhite
    chats_unreadCounterText/chats_unreadCounter chats_unreadCounterText/chats_unreadCounterMuted
    chat_messageTextIn/chat_inBubble chat_messageTextOut/chat_outBubble chat_inTimeText/chat_inBubble
    chat_outTimeText/chat_outBubble chat_messageLinkIn/chat_inBubble chat_messageLinkOut/chat_outBubble
    chat_inTimeSelectedText/chat_inBubbleSelected chat_outTimeSelectedText/chat_outBubbleSelected
    chat_inMediaIcon/chat_inLoader chat_outMediaIcon/chat_outLoader chat_outInstant/chat_outBubble
    dialogTextBlack/dialogBackground dialogTextGray3/dialogBackground dialogTextBlue2/dialogBackground
    glass_tabSelectedText/glass_targetMainTabs actionBarDefaultSubmenuItem/actionBarDefaultSubmenuBackground
    featuredStickers_buttonText/featuredStickers_addButton chats_actionIcon/chats_actionBackground
    chat_messagePanelText/chat_messagePanelBackground checkboxCheck/checkbox switchTrackChecked/windowBackgroundWhite'''


def main():
    night = read_night()
    for name in THEMES:
        theme = make(name, night)
        for pair in PAIRS.split():
            front, back = (theme.get(key, 0xffffffff) for key in pair.split('/'))
            if front >> 24 != 255:
                part = (front >> 24) / 255
                r, g, b = mix(rgb(back), rgb(front), part)
                front = (r << 16) | (g << 8) | b
            value = contrast(front, back)
            if value < 4.5:
                print(f'{name}: {pair} {value:.1f}')
        if '--check' in sys.argv:
            continue
        with open(os.path.join(ASSETS, name + '.attheme'), 'w') as f:
            for key in sorted(theme):
                color = theme[key]
                f.write(f'{key}={color - (1 << 32) if color >> 31 else color}\n')


if __name__ == '__main__':
    main()
