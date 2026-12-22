package ru.lexa.igmod;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;
import org.luckypray.dexkit.result.MethodDataList;
import org.luckypray.dexkit.result.UsingFieldData;

import java.lang.reflect.Field;
import java.lang.reflect.Member;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * Незаметный просмотр сторис.
 *
 * Как это устроено в Instagram 453.0.0.55.79 (имена обфусцированы, здесь — для
 * ориентира, в коде они не зашиты):
 *
 *   PendingReelSeenState (X.01Bz) накапливает отметки о просмотре и методом
 *   A04(UserSession) превращает их в запрос "media/seen/?reel=%s&live_vod=0".
 *   Этот метод читает ровно пять своих коллекций: A04..A07 (HashMap) и A08 (List).
 *
 *   Отправляют его два независимых пути:
 *     - PendingReelSeenStateStore.A0Q(state)  -- напрямую, под проверкой A0B()
 *     - базовый AbstractC1615306Wy.A0P()      -- generic-флаш, через A0K(obj),
 *                                                проверку A0B() не смотрит
 *
 * Оба сходятся в A04. Поэтому перехватываем именно его и прямо перед сборкой
 * запроса очищаем накопленное: запрос уходит, но пустой.
 *
 * Почему так, а не иначе:
 *   - глушить A04 целиком нельзя, вызывающий ждёт объект запроса;
 *   - A0K тоже нельзя занулить, A0P сразу вызывает у результата .A0B(...);
 *   - A0P в базовом классе общий для десятков других хранилищ, глушить опасно.
 * А пустой запрос безопасен: внутренняя бухгалтерия приложения не ломается,
 * локальные «кружки прочитанного» продолжают работать, на сервер не уходит ничего.
 */
final class GhostStoryView {

    /**
     * Зацепка. Обфускация не трогает адреса эндпоинтов: сервер ждёт их буквально.
     * В 453.0.0.55.79 строка встречается в приложении РОВНО ОДИН РАЗ.
     */
    private static final String SEEN_ENDPOINT = "media/seen/";

    private GhostStoryView() {
    }

    static boolean install(DexKitBridge bridge, ClassLoader loader) {
        MethodDataList found;
        try {
            found = bridge.findMethod(FindMethod.create().matcher(
                    MethodMatcher.create().usingStrings(SEEN_ENDPOINT)));
        } catch (Throwable t) {
            ModuleEntry.Log.e("ghost: DexKit query failed", t);
            return false;
        }

        if (found.isEmpty()) {
            ModuleEntry.Log.e("ghost: anchor not found -- Instagram changed the "
                    + "endpoint, feature is OFF", null);
            return false;
        }
        if (found.size() > 1) {
            // Не ошибка, но стоит знать: раньше было строго одно совпадение.
            ModuleEntry.Log.i("ghost: anchor matched " + found.size() + " method(s)");
        }

        int hooked = 0;
        for (MethodData md : found) {
            if (!md.isMethod()) {
                continue; // в 460 строка есть и в статическом инициализаторе
            }
            if (hookOne(md, loader)) {
                hooked++;
            }
        }
        return hooked > 0;
    }

    /**
     * Ставит хук на один метод -- но только если удалось точно установить, какие
     * коллекции он читает. Не удалось -- метод пропускается: гадать и чистить
     * всё подряд в живом приложении опаснее, чем не включить функцию.
     */
    private static boolean hookOne(MethodData md, ClassLoader loader) {
        final Member target;
        try {
            target = md.getMethodInstance(loader);
        } catch (Throwable t) {
            ModuleEntry.Log.e("ghost: could not resolve " + md.getDescriptor(), t);
            return false;
        }

        if (Modifier.isStatic(target.getModifiers())) {
            // Отметки лежат в экземпляре; у статического метода чистить нечего.
            ModuleEntry.Log.i("ghost: skip static " + md.getDescriptor());
            return false;
        }

        final List<Field> fields = seenStateFields(md, loader, target.getDeclaringClass());
        if (fields.isEmpty()) {
            ModuleEntry.Log.e("ghost: no seen-state collections in "
                    + md.getDescriptor() + " -- not hooking it", null);
            return false;
        }

        try {
            XposedBridge.hookMethod(target, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!ModSettings.on(ModSettings.GHOST_STORY)) {
                        return;
                    }
                    clearPending(param.thisObject, fields);
                }
            });
        } catch (Throwable t) {
            ModuleEntry.Log.e("ghost: could not hook " + md.getDescriptor(), t);
            return false;
        }

        StringBuilder names = new StringBuilder();
        for (Field f : fields) {
            if (names.length() > 0) {
                names.append(", ");
            }
            names.append(f.getName());
        }
        ModuleEntry.Log.i("ghost: hooked " + md.getDescriptor()
                + " clearing [" + names + "]");
        return true;
    }

    /**
     * Поля, которые чистим: те, что перехваченный метод сам ЧИТАЕТ при сборке
     * запроса, объявлены в его же классе, не статические и держат коллекцию.
     *
     * Имена (A04..A08) меняются с каждой версией, поэтому не перечисляем их, а
     * берём из DexKit. Так в выборку не попадают ни служебные String, ни LRU-кэш,
     * ни чужие поля -- в отличие от прежней чистки всех коллекций объекта.
     */
    private static List<Field> seenStateFields(MethodData md, ClassLoader loader,
                                               Class<?> owner) {
        List<Field> out = new ArrayList<>();
        List<UsingFieldData> using;
        try {
            using = md.getUsingFields();
        } catch (Throwable t) {
            ModuleEntry.Log.e("ghost: getUsingFields failed for " + md.getDescriptor(), t);
            return out;
        }

        for (UsingFieldData u : using) {
            if (u.getUsingType() == null || !u.getUsingType().isRead()) {
                continue;
            }
            Field f;
            try {
                f = u.getField().getFieldInstance(loader);
            } catch (Throwable t) {
                continue;
            }
            if (Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            if (!f.getDeclaringClass().equals(owner)) {
                continue;
            }
            if (!Map.class.isAssignableFrom(f.getType())
                    && !Collection.class.isAssignableFrom(f.getType())) {
                continue;
            }
            try {
                f.setAccessible(true);
            } catch (Throwable t) {
                continue;
            }
            if (!out.contains(f)) {
                out.add(f);
            }
        }
        return out;
    }

    /** Опустошает заранее отобранные коллекции на объекте состояния. */
    private static void clearPending(Object state, List<Field> fields) {
        if (state == null) {
            return;
        }
        int cleared = 0;
        for (Field f : fields) {
            try {
                Object v = f.get(state);
                if (v instanceof Map) {
                    if (!((Map<?, ?>) v).isEmpty()) {
                        ((Map<?, ?>) v).clear();
                        cleared++;
                    }
                } else if (v instanceof Collection) {
                    if (!((Collection<?>) v).isEmpty()) {
                        ((Collection<?>) v).clear();
                        cleared++;
                    }
                }
            } catch (Throwable ignored) {
                // Неизменяемая коллекция или закрытое поле -- пропускаем молча,
                // иначе засорим лог на каждом открытии сторис.
            }
        }
        if (cleared > 0) {
            ModuleEntry.Log.i("ghost: dropped seen-state from " + cleared + " collection(s)");
        }
    }
}
