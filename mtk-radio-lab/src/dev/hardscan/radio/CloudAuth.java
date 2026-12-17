package dev.hardscan.radio;

/** Pure result routing. Only fixed text and numeric platform codes may reach the UI. */
final class CloudAuth {
    interface Receiver {
        void account();
        void consent();
        void fail(String reason);
    }

    static void result(boolean consent,int status,boolean data,Receiver target) {
        String step=consent?"Согласие Google":"Выбор аккаунта";
        if(consent && data) {
            // A non-OK result can carry an ApiException. Parse it, but never
            // accept credentials until the caller has checked RESULT_OK.
            target.consent();
        } else if(status!= -1 || !data) target.fail(activity(step,status));
        else target.account();
    }

    static boolean accept(int status,boolean pending,Receiver target){
        if(status!=-1){target.fail(activity("Согласие Google",status));return false;}
        if(!pending){target.fail("FLOW_RESET · Выберите аккаунт заново.");return false;}
        return true;
    }
    static String activity(String step,int status) {
        return step+" · Android "+status+" · "+(status==0?
                "Google закрыл окно без результата. Причина не указана.":
                status== -1?"Google закрыл окно без результата.":"Неожиданный результат.");
    }
    static String services(int code) {
        String hint;
        switch(code) {
            case 1: hint="Установите сервисы Google Play.";break;
            case 2: hint="Обновите сервисы Google Play.";break;
            case 3: hint="Включите сервисы Google Play.";break;
            case 9: hint="Не удалось проверить подлинность сервисов Google Play.";break;
            case 18: hint="Дождитесь обновления сервисов Google Play.";break;
            default: hint="Проверьте доступность сервисов Google Play.";
        }
        return "Play services "+code+" · "+hint;
    }
    static String google(String step,int code) {
        String hint;
        switch(code) {
            case 10: hint="Ошибка конфигурации. Сверьте Android OAuth, пакет приложения и SHA-1 сертификата APK.";break;
            case 4: hint="Требуется вход в аккаунт Google.";break;
            case 5: hint="Проверьте выбранный аккаунт Google.";break;
            case 7: hint="Ошибка сети. Проверьте подключение.";break;
            case 15: hint="Истекло время ожидания.";break;
            case 16: hint="Запрос отменён или прерван.";break;
            case 17: hint="API недоступен. Проверьте сервисы Google Play.";break;
            default: hint="Не удалось получить доступ. Повторите вход.";
        }
        return step+" · Google "+code+" · "+hint;
    }
    static String grant(boolean resolution,boolean alreadyResolved,boolean token,boolean scope) {
        if(resolution) return alreadyResolved?"RESOLUTION_LOOP · Google снова запросил согласие.":"RESOLVE";
        if(!token) return "NO_TOKEN · Google не выдал доступ.";
        if(!scope) return "NO_SCOPE · Не предоставлен доступ к файлам приложения на Диске.";
        return "FOLDER";
    }
}
