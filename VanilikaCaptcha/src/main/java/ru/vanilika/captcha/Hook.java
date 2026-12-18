package ru.vanilika.captcha;

/** Необязательные подключения (ProtocolLib), загружаются по имени класса */
interface Hook {
    void register();

    void unregister();
}
