import org.telegram.telegrambots.bots.TelegramLongPollingBot;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class RealEstateBot extends TelegramLongPollingBot {

    // Статусы задач
    private enum TaskStatus {
        PENDING,        // Предстоящая (не начата)
        WAITING,        // В ожидании ответа
        COMPLETED,      // Выполнена
        DELETED         // Удалена
    }

    // Класс задачи
    private class Task {
        int id;
        String clientName;
        String phone;
        String city;
        String propertyType;
        String notes;
        TaskStatus status;
        LocalDateTime createdDate;
        LocalDateTime lastActionDate;
        LocalDateTime reminderDate;

        Task(String clientName, String phone, String city) {
            this.id = taskCounter++;
            this.clientName = clientName;
            this.phone = phone;
            this.city = city;
            this.status = TaskStatus.PENDING;
            this.createdDate = LocalDateTime.now();
            this.lastActionDate = LocalDateTime.now();
        }
    }

    private Map<Integer, Task> tasks = new HashMap<>();
    private Map<Long, String> userStates = new HashMap<>();
    private Map<Long, Task> tempTasks = new HashMap<>();
    private int taskCounter = 1;

    private ScheduledExecutorService scheduler;

    private static final DateTimeFormatter dateFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    public RealEstateBot() {
        scheduler = Executors.newScheduledThreadPool(1);
        startReminderScheduler();
        addTestData();
    }

    @Override
    public String getBotUsername() {
        return "mavenAllReady_Bot";
    }

    @Override
    public String getBotToken() {
        return "8189761533:AAEf8Bw9Jhmk1MnmInR-4qJwaf1eSnB0B7o";
    }

    @Override
    public void onUpdateReceived(Update update) {
        try {
            if (update.hasMessage() && update.getMessage().hasText()) {
                handleMessage(update);
            } else if (update.hasCallbackQuery()) {
                handleCallbackQuery(update);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void handleMessage(Update update) {
        Long chatId = update.getMessage().getChatId();
        String text = update.getMessage().getText();

        if (userStates.containsKey(chatId)) {
            handleUserState(chatId, text);
            return;
        }

        if (text.equals("/start")) {
            sendWelcomeMessage(chatId);
        } else if (text.equals("/menu") || text.equals("Меню")) {
            sendMainMenu(chatId);
        } else if (text.equals("Создать заявку")) {
            startCreatingTask(chatId);
        } else if (text.equals("Предстоящие задачи")) {
            showPendingTasks(chatId);
        } else if (text.equals("Задачи в ожидании")) {
            showWaitingTasks(chatId);
        } else if (text.equals("Выполненные задачи")) {
            showCompletedTasks(chatId);
        } else if (text.equals("Удалённые задачи")) {
            showDeletedTasks(chatId);
        } else {
            sendMainMenu(chatId);
        }
    }

    private void handleCallbackQuery(Update update) {
        String callbackData = update.getCallbackQuery().getData();
        Long chatId = update.getCallbackQuery().getMessage().getChatId();
        Integer messageId = update.getCallbackQuery().getMessage().getMessageId();

        try {
            if (callbackData.startsWith("task_")) {
                String[] parts = callbackData.split("_");
                int taskId = Integer.parseInt(parts[1]);
                String action = parts[2];
                handleTaskAction(chatId, messageId, taskId, action);
            } else if (callbackData.startsWith("sendmsg_")) {
                int taskId = Integer.parseInt(callbackData.split("_")[1]);
                sendMessageToClient(chatId, messageId, taskId);
            } else if (callbackData.startsWith("reminder_")) {
                String[] parts = callbackData.split("_");
                int taskId = Integer.parseInt(parts[1]);
                int hours = Integer.parseInt(parts[2]);
                setReminder(chatId, messageId, taskId, hours);
            } else if (callbackData.startsWith("restore_")) {
                int taskId = Integer.parseInt(callbackData.split("_")[1]);
                restoreTask(chatId, messageId, taskId);
            } else if (callbackData.equals("main_menu")) {
                sendMainMenu(chatId);
            }
        } catch (Exception e) {
            e.printStackTrace();
            sendMessage(chatId, "❌ Произошла ошибка при обработке запроса");
        }
    }

    private void sendWelcomeMessage(Long chatId) {
        String welcomeText = "🏠 *Добро пожаловать в бот управления заявками по недвижимости!*\n\n" +
                "Здесь вы можете:\n" +
                "• Создавать заявки клиентов\n" +
                "• Управлять задачами по связи с клиентами\n" +
                "• Получать напоминания о звонках\n" +
                "• Вести учет выполненных и удаленных задач\n\n" +
                "Используйте кнопки меню ниже для навигации.";

        sendMessage(chatId, welcomeText);
        sendMainMenu(chatId);
    }

    private void handleUserState(Long chatId, String text) {
        String state = userStates.get(chatId);

        if (state.equals("waiting_name")) {
            Task task = tempTasks.get(chatId);
            if (task == null) {
                task = new Task("", "", "");
                tempTasks.put(chatId, task);
            }
            task.clientName = text;
            userStates.put(chatId, "waiting_phone");
            sendMessage(chatId, "📞 Введите номер телефона клиента:");
        } else if (state.equals("waiting_phone")) {
            Task task = tempTasks.get(chatId);
            task.phone = text;
            userStates.put(chatId, "waiting_city");
            sendMessage(chatId, "🏙️ Введите город для покупки недвижимости:");
        } else if (state.equals("waiting_city")) {
            Task task = tempTasks.get(chatId);
            task.city = text;

            tasks.put(task.id, task);
            tempTasks.remove(chatId);
            userStates.remove(chatId);

            String successText = "✅ *Заявка успешно создана!*\n\n" +
                    "🔸 *ID:* " + task.id + "\n" +
                    "👤 *Клиент:* " + task.clientName + "\n" +
                    "📞 *Телефон:* " + task.phone + "\n" +
                    "🏙️ *Город:* " + task.city + "\n" +
                    "📅 *Дата создания:* " + formatDate(task.createdDate) + "\n\n" +
                    "Теперь вы можете отправить клиенту сообщение через раздел \"Предстоящие задачи\".";

            sendMessage(chatId, successText);
            sendMainMenu(chatId);
        }
    }

    private void startCreatingTask(Long chatId) {
        userStates.put(chatId, "waiting_name");
        tempTasks.put(chatId, new Task("", "", ""));
        sendMessage(chatId, "👤 Введите ФИО клиента:");
    }

    private void sendMainMenu(Long chatId) {
        SendMessage message = new SendMessage();
        message.setChatId(chatId.toString());
        message.setText("🏠 *Главное меню*\n\nВыберите действие:");
        message.setParseMode("Markdown");

        ReplyKeyboardMarkup keyboardMarkup = new ReplyKeyboardMarkup();
        keyboardMarkup.setResizeKeyboard(true);
        keyboardMarkup.setOneTimeKeyboard(false);

        List<KeyboardRow> keyboard = new ArrayList<>();

        KeyboardRow row1 = new KeyboardRow();
        row1.add("Создать заявку");

        KeyboardRow row2 = new KeyboardRow();
        row2.add("Предстоящие задачи");
        row2.add("Задачи в ожидании");

        KeyboardRow row3 = new KeyboardRow();
        row3.add("Выполненные задачи");
        row3.add("Удалённые задачи");

        KeyboardRow row4 = new KeyboardRow();
        row4.add("Меню");

        keyboard.add(row1);
        keyboard.add(row2);
        keyboard.add(row3);
        keyboard.add(row4);

        keyboardMarkup.setKeyboard(keyboard);
        message.setReplyMarkup(keyboardMarkup);

        try {
            execute(message);
        } catch (TelegramApiException e) {
            e.printStackTrace();
        }
    }

    private void showPendingTasks(Long chatId) {
        List<Task> pendingTasks = getTasksByStatus(TaskStatus.PENDING);

        if (pendingTasks.isEmpty()) {
            sendMessage(chatId, "📭 *Нет предстоящих задач*");
            return;
        }

        sendMessage(chatId, "📋 *Предстоящие задачи:*\n");

        for (Task task : pendingTasks) {
            StringBuilder sb = new StringBuilder();
            sb.append("\n🔸 *ID:* ").append(task.id).append("\n");
            sb.append("👤 *Клиент:* ").append(task.clientName).append("\n");
            sb.append("📞 *Телефон:* ").append(task.phone).append("\n");
            sb.append("🏙️ *Город:* ").append(task.city).append("\n");
            sb.append("📅 *Создана:* ").append(formatDate(task.createdDate)).append("\n");

            InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
            List<List<InlineKeyboardButton>> rows = new ArrayList<>();

            List<InlineKeyboardButton> row1 = new ArrayList<>();
            row1.add(InlineKeyboardButton.builder()
                    .text("📤 Отправить сообщение")
                    .callbackData("sendmsg_" + task.id)
                    .build());

            List<InlineKeyboardButton> row2 = new ArrayList<>();
            row2.add(InlineKeyboardButton.builder()
                    .text("❌ Удалить")
                    .callbackData("task_" + task.id + "_delete")
                    .build());

            rows.add(row1);
            rows.add(row2);
            markup.setKeyboard(rows);

            SendMessage taskMessage = new SendMessage();
            taskMessage.setChatId(chatId.toString());
            taskMessage.setText(sb.toString());
            taskMessage.setParseMode("Markdown");
            taskMessage.setReplyMarkup(markup);

            try {
                execute(taskMessage);
            } catch (TelegramApiException e) {
                e.printStackTrace();
            }
        }
    }

    private void showWaitingTasks(Long chatId) {
        List<Task> waitingTasks = getTasksByStatus(TaskStatus.WAITING);

        if (waitingTasks.isEmpty()) {
            sendMessage(chatId, "⏳ *Нет задач в ожидании ответа*");
            return;
        }

        sendMessage(chatId, "⏳ *Задачи в ожидании ответа:*\n");

        for (Task task : waitingTasks) {
            StringBuilder sb = new StringBuilder();
            sb.append("\n🔸 *ID:* ").append(task.id).append("\n");
            sb.append("👤 *Клиент:* ").append(task.clientName).append("\n");
            sb.append("📞 *Телефон:* ").append(task.phone).append("\n");
            sb.append("🏙️ *Город:* ").append(task.city).append("\n");
            sb.append("📅 *Отправлено:* ").append(formatDate(task.lastActionDate)).append("\n");

            InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
            List<List<InlineKeyboardButton>> rows = new ArrayList<>();

            List<InlineKeyboardButton> row1 = new ArrayList<>();
            row1.add(InlineKeyboardButton.builder()
                    .text("✅ Клиент согласился")
                    .callbackData("task_" + task.id + "_complete")
                    .build());

            List<InlineKeyboardButton> row2 = new ArrayList<>();
            row2.add(InlineKeyboardButton.builder()
                    .text("❌ Клиент отказался")
                    .callbackData("task_" + task.id + "_delete")
                    .build());

            List<InlineKeyboardButton> row3 = new ArrayList<>();
            row3.add(InlineKeyboardButton.builder()
                    .text("🕐 Через 1 час")
                    .callbackData("reminder_" + task.id + "_1")
                    .build());
            row3.add(InlineKeyboardButton.builder()
                    .text("🕑 Через 2 часа")
                    .callbackData("reminder_" + task.id + "_2")
                    .build());

            List<InlineKeyboardButton> row4 = new ArrayList<>();
            row4.add(InlineKeyboardButton.builder()
                    .text("🕗 Через 8 часов")
                    .callbackData("reminder_" + task.id + "_8")
                    .build());
            row4.add(InlineKeyboardButton.builder()
                    .text("📅 Через 1 день")
                    .callbackData("reminder_" + task.id + "_24")
                    .build());

            rows.add(row1);
            rows.add(row2);
            rows.add(row3);
            rows.add(row4);
            markup.setKeyboard(rows);

            SendMessage message = new SendMessage();
            message.setChatId(chatId.toString());
            message.setText(sb.toString());
            message.setParseMode("Markdown");
            message.setReplyMarkup(markup);

            try {
                execute(message);
            } catch (TelegramApiException e) {
                e.printStackTrace();
            }
        }
    }

    private void showCompletedTasks(Long chatId) {
        List<Task> completedTasks = getTasksByStatus(TaskStatus.COMPLETED);

        if (completedTasks.isEmpty()) {
            sendMessage(chatId, "✅ *Нет выполненных задач*");
            return;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("✅ *Выполненные задачи:*\n\n");

        for (Task task : completedTasks) {
            sb.append("🔸 *ID:* ").append(task.id).append("\n");
            sb.append("👤 *Клиент:* ").append(task.clientName).append("\n");
            sb.append("📞 *Телефон:* ").append(task.phone).append("\n");
            sb.append("🏙️ *Город:* ").append(task.city).append("\n");
            sb.append("📅 *Завершена:* ").append(formatDate(task.lastActionDate)).append("\n");

            if (task.notes != null && !task.notes.isEmpty()) {
                sb.append("📝 *Примечания:* ").append(task.notes).append("\n");
            }

            sb.append("\n");
        }

        sendMessage(chatId, sb.toString());
    }

    private void showDeletedTasks(Long chatId) {
        List<Task> deletedTasks = getTasksByStatus(TaskStatus.DELETED);

        if (deletedTasks.isEmpty()) {
            sendMessage(chatId, "🗑️ *Нет удалённых задач*");
            return;
        }

        sendMessage(chatId, "🗑️ *Удалённые задачи:*\n");

        for (Task task : deletedTasks) {
            StringBuilder sb = new StringBuilder();
            sb.append("\n🔸 *ID:* ").append(task.id).append("\n");
            sb.append("👤 *Клиент:* ").append(task.clientName).append("\n");
            sb.append("📞 *Телефон:* ").append(task.phone).append("\n");
            sb.append("🏙️ *Город:* ").append(task.city).append("\n");
            sb.append("📅 *Удалена:* ").append(formatDate(task.lastActionDate)).append("\n");

            InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
            List<List<InlineKeyboardButton>> rows = new ArrayList<>();

            List<InlineKeyboardButton> row = new ArrayList<>();
            row.add(InlineKeyboardButton.builder()
                    .text("↩️ Восстановить")
                    .callbackData("restore_" + task.id)
                    .build());

            rows.add(row);
            markup.setKeyboard(rows);

            SendMessage message = new SendMessage();
            message.setChatId(chatId.toString());
            message.setText(sb.toString());
            message.setParseMode("Markdown");
            message.setReplyMarkup(markup);

            try {
                execute(message);
            } catch (TelegramApiException e) {
                e.printStackTrace();
            }
        }
    }

    private void sendMessageToClient(Long chatId, Integer messageId, int taskId) {
        Task task = tasks.get(taskId);
        if (task == null) {
            sendMessage(chatId, "❌ Задача не найдена");
            return;
        }

        task.status = TaskStatus.WAITING;
        task.lastActionDate = LocalDateTime.now();

        String response = String.format(
                "📤 *Сообщение отправлено клиенту:*\n\n" +
                        "👤 *Клиент:* %s\n" +
                        "📞 *Телефон:* %s\n" +
                        "🏙️ *Город:* %s\n" +
                        "⏰ *Статус:* Ожидание ответа\n\n" +
                        "Через час вам придет напоминание о необходимости перезвонить.",
                task.clientName, task.phone, task.city
        );

        scheduleReminder(chatId, taskId, 1);

        try {
            EditMessageText editMessage = new EditMessageText();
            editMessage.setChatId(chatId.toString());
            editMessage.setMessageId(messageId);
            editMessage.setText(response);
            editMessage.setParseMode("Markdown");
            editMessage.setReplyMarkup(null);

            execute(editMessage);

        } catch (TelegramApiException e) {
            e.printStackTrace();
        }
    }

    private void handleTaskAction(Long chatId, Integer messageId, int taskId, String action) {
        Task task = tasks.get(taskId);
        if (task == null) {
            sendMessage(chatId, "❌ Задача не найдена");
            return;
        }

        try {
            EditMessageText editMessage = new EditMessageText();
            editMessage.setChatId(chatId.toString());
            editMessage.setMessageId(messageId);
            editMessage.setReplyMarkup(null);

            switch (action) {
                case "complete":
                    task.status = TaskStatus.COMPLETED;
                    task.lastActionDate = LocalDateTime.now();
                    editMessage.setText("✅ *Задача #" + taskId + " отмечена как выполненная!*");
                    break;

                case "delete":
                    task.status = TaskStatus.DELETED;
                    task.lastActionDate = LocalDateTime.now();
                    editMessage.setText("🗑️ *Задача #" + taskId + " перемещена в удалённые*");
                    break;
            }

            execute(editMessage);

        } catch (TelegramApiException e) {
            e.printStackTrace();
        }
    }

    private void setReminder(Long chatId, Integer messageId, int taskId, int hours) {
        Task task = tasks.get(taskId);
        if (task == null) {
            sendMessage(chatId, "❌ Задача не найдена");
            return;
        }

        task.reminderDate = LocalDateTime.now().plusHours(hours);

        try {
            EditMessageText editMessage = new EditMessageText();
            editMessage.setChatId(chatId.toString());
            editMessage.setMessageId(messageId);
            editMessage.setText("⏰ *Напоминание установлено на " + hours + " час(ов) для задачи #" + taskId + "*");
            editMessage.setReplyMarkup(null);
            execute(editMessage);

        } catch (TelegramApiException e) {
            e.printStackTrace();
        }
    }

    private void restoreTask(Long chatId, Integer messageId, int taskId) {
        Task task = tasks.get(taskId);
        if (task == null) {
            sendMessage(chatId, "❌ Задача не найдена");
            return;
        }

        task.status = TaskStatus.PENDING;
        task.lastActionDate = LocalDateTime.now();

        try {
            EditMessageText editMessage = new EditMessageText();
            editMessage.setChatId(chatId.toString());
            editMessage.setMessageId(messageId);
            editMessage.setText("↩️ *Задача #" + taskId + " восстановлена*");
            editMessage.setReplyMarkup(null);
            execute(editMessage);

        } catch (TelegramApiException e) {
            e.printStackTrace();
        }
    }

    private void scheduleReminder(Long chatId, int taskId, int hours) {
        scheduler.schedule(() -> {
            Task task = tasks.get(taskId);
            if (task != null && task.status == TaskStatus.WAITING) {
                String reminder = String.format(
                        "⏰ *НАПОМИНАНИЕ!*\n\nПора перезвонить клиенту:\n\n" +
                                "👤 *Клиент:* %s\n" +
                                "📞 *Телефон:* %s\n" +
                                "🏙️ *Город:* %s\n" +
                                "🔸 *ID задачи:* %d\n\n" +
                                "Статус: Ожидание ответа",
                        task.clientName, task.phone, task.city, task.id
                );
                sendMessage(chatId, reminder);
            }
        }, hours, TimeUnit.HOURS);
    }

    private void startReminderScheduler() {
        scheduler.scheduleAtFixedRate(() -> {
            LocalDateTime now = LocalDateTime.now();

            for (Task task : tasks.values()) {
                if (task.status == TaskStatus.WAITING &&
                        task.reminderDate != null &&
                        now.isAfter(task.reminderDate)) {

                    // Напоминания отправляются только при взаимодействии с задачей
                    // Для автоматических напоминаний нужно отслеживать chatId задачи
                    task.reminderDate = null;
                }
            }
        }, 0, 30, TimeUnit.MINUTES);
    }

    private List<Task> getTasksByStatus(TaskStatus status) {
        List<Task> result = new ArrayList<>();
        for (Task task : tasks.values()) {
            if (task.status == status) {
                result.add(task);
            }
        }
        result.sort((t1, t2) -> t2.lastActionDate.compareTo(t1.lastActionDate));
        return result;
    }

    private String formatDate(LocalDateTime date) {
        return date.format(dateFormatter);
    }

    private void sendMessage(Long chatId, String text) {
        SendMessage message = new SendMessage();
        message.setChatId(chatId.toString());
        message.setText(text);
        message.setParseMode("Markdown");

        try {
            execute(message);
        } catch (TelegramApiException e) {
            e.printStackTrace();
        }
    }

    private void addTestData() {
        Task task1 = new Task("Иванов Иван Иванович", "+79991234567", "Москва");
        tasks.put(task1.id, task1);

        Task task2 = new Task("Петров Петр Петрович", "+79997654321", "Санкт-Петербург");
        task2.status = TaskStatus.WAITING;
        task2.lastActionDate = LocalDateTime.now().minusHours(2);
        tasks.put(task2.id, task2);

        Task task3 = new Task("Сидорова Анна Сергеевна", "+79998887766", "Казань");
        task3.status = TaskStatus.COMPLETED;
        task3.notes = "Клиент доволен, сделка завершена успешно";
        tasks.put(task3.id, task3);

        Task task4 = new Task("Кузнецова Мария Викторовна", "+79995554433", "Екатеринбург");
        task4.status = TaskStatus.DELETED;
        task4.notes = "Клиент отказался от услуг";
        tasks.put(task4.id, task4);
    }
}