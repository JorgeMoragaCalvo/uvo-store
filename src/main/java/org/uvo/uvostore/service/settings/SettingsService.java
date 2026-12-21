package org.uvo.uvostore.service.settings;

public interface SettingsService {
    GeneralSettingsDto getGeneralSettings();

    // Ports SettingsForm::save(). The POS connection's keys (IMP-08, V38) are written here only to
    // PosConnectionKey through PosConnectionKeyService, never to the plain-text settings table.
    GeneralSettingsDto updateGeneralSettings(GeneralSettingsUpdateRequest command);
}
