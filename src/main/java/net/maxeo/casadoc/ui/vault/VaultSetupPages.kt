package net.maxeo.casadoc.ui.vault

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.VaultFlow
import net.maxeo.casadoc.VaultFlow.Ask
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.Banner
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.vault.VaultSetup
import net.maxeo.casadoc.vault.VaultSetup.Step

/** I passi per fare una cassaforte, o solo il suo codice. */
@Composable
internal fun Reserved.SetupPage(flow: VaultFlow, setup: VaultSetup, activity: Activity) = when (setup.step) {
    Step.WHAT -> WhatPage(flow, setup)
    Step.LEVEL -> VaultPage(flow, stringResource(R.string.vault_choose_level), { MainButton(stringResource(R.string.vault_next), onClick = setup::next) }) {
        Lead(stringResource(R.string.vault_choose_level_lead))
        LevelChoice(setup.level) { setup.level = it }
        HowItWorks(HOW_LEVELS)
    }
    Step.PASSWORD -> VaultPage(flow, stringResource(R.string.vault_password_title), { MainButton(stringResource(R.string.vault_next), onClick = setup::next) }) {
        Lead(stringResource(R.string.vault_password_lead))
        NewPasswordFields(setup.password, setup::next)
    }
    Step.CODE -> CodePage(flow, setup)
    Step.SHOW -> ShowPage(flow, setup, activity)
    Step.CHECK -> CheckPage(flow, setup, activity)
    Step.READY -> ReadyPage(flow, setup)
}

@Composable
private fun Reserved.WhatPage(flow: VaultFlow, setup: VaultSetup) = VaultPage(flow, stringResource(R.string.vault_title), {
    MainButton(stringResource(R.string.vault_next), onClick = setup::next)
    QuietButton(stringResource(R.string.vault_not_now), onClick = flow::leave)
}) {
    Lead(stringResource(R.string.vault_what_lead))
    Fact(Icons.Safe, stringResource(R.string.vault_what_sealed), stringResource(R.string.vault_what_sealed_detail))
    Fact(Icons.Finger, stringResource(R.string.vault_what_yours), stringResource(R.string.vault_what_yours_detail))
    Fact(Icons.Warning, stringResource(R.string.vault_what_lost), stringResource(R.string.vault_what_lost_detail), warn = true)
    HowItWorks(HOW_FILES)
}

@Composable
private fun Reserved.CodePage(flow: VaultFlow, setup: VaultSetup) = VaultPage(flow, stringResource(R.string.vault_code), {
    MainButton(stringResource(R.string.vault_code_create), Icons.Key, !flow.busy, setup::makeCode)
    QuietButton(stringResource(R.string.vault_without_code), !flow.busy, setup::refuse)
}) {
    Lead(stringResource(R.string.vault_code_lead))
    Fact(Icons.Restore, stringResource(R.string.vault_code_phone), stringResource(R.string.vault_code_phone_detail))
    Fact(Icons.Lock, stringResource(R.string.vault_code_lock), stringResource(R.string.vault_code_lock_detail))
    Fact(Icons.Warning, stringResource(R.string.vault_code_broken), stringResource(R.string.vault_code_broken_detail), warn = true)
    HowItWorks(HOW_CODE)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Reserved.ShowPage(flow: VaultFlow, setup: VaultSetup, activity: Activity) = VaultPage(flow, stringResource(R.string.vault_show_title), {
    MainButton(stringResource(R.string.vault_show_kept), enabled = !flow.busy, onClick = setup::next)
}) {
    val code = setup.code ?: return@VaultPage
    Lead(stringResource(R.string.vault_show_lead))
    CodeGroups(code.text)
    FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(8.dp)) {
        val each = Modifier.weight(1f).widthIn(min = 128.dp)
        LineButton(stringResource(R.string.common_print), Icons.Print, each) { if (!printCode(activity, code.text)) flow.tell(UiText(R.string.common_cannot_print)) }
        LineButton(stringResource(R.string.common_save), Icons.Save, each, !flow.busy) { flow.ask = Ask.SAVE_CODE }
    }
    Banner(Icons.Warning, stringResource(R.string.vault_show_note))
}

@Composable
private fun Reserved.CheckPage(flow: VaultFlow, setup: VaultSetup, activity: Activity) {
    val verify = { flow.verifyGroups(activity) }
    VaultPage(flow, stringResource(R.string.vault_check_title), {
        MainButton(stringResource(R.string.vault_check), enabled = !flow.busy, onClick = verify)
        QuietButton(stringResource(R.string.vault_check_again), !flow.busy, flow::back)
    }) {
        Lead(stringResource(R.string.vault_check_lead))
        setup.groups.forEachIndexed { i, group ->
            CodeField(setup.typed[i], stringResource(R.string.vault_code_group, group + 1), if (setup.wrong == i) stringResource(R.string.vault_check_wrong, group + 1) else null, onDone = verify) { if (it.length <= 6) setup.type(i, it) }
        }
    }
}

@Composable
private fun Reserved.ReadyPage(flow: VaultFlow, setup: VaultSetup) = VaultPage(flow, null, {
    MainButton(stringResource(R.string.vault_open_it), onClick = flow::showItems)
    QuietButton(stringResource(R.string.vault_ready_back), onClick = flow::leave)
}) {
    BigMark(Icons.Check, stringResource(R.string.vault_ready_title), stringResource(R.string.vault_ready_lead, stringResource(nameOf(setup.level))))
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp)) {
            Fact(Icons.Add, stringResource(R.string.vault_ready_create), stringResource(R.string.vault_ready_create_detail))
            Fact(Icons.Move, stringResource(R.string.vault_ready_move), stringResource(R.string.vault_ready_move_detail))
        }
    }
    Banner(Icons.Warning, stringResource(R.string.vault_ready_traces))
    if (!flow.hasCode) {
        Banner(Icons.Key, stringResource(R.string.vault_ready_no_code))
        LineButton(stringResource(R.string.vault_ready_make_code), Icons.Key, onClick = flow::addCode)
    }
}
