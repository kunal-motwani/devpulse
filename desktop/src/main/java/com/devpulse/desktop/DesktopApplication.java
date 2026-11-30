package com.devpulse.desktop;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import javafx.application.Application;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Separator;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

public class DesktopApplication extends Application {
    private static final String DEFAULT_BASE_URL = "http://localhost:8080";

    private final List<RecommendationItem> allItems = new ArrayList<>();
    private final ObservableList<RecommendationItem> visibleItems = FXCollections.observableArrayList();
    private final Map<String, Instant> snoozedUntil = new HashMap<>();
    private final Set<String> handledIds = new HashSet<>();

    private String rawJson = "";
    private String prettyJson = "";

    private TextField baseUrlField;
    private TextField searchField;
    private ComboBox<String> repoFilter;
    private ComboBox<String> priorityFilter;
    private ComboBox<String> kindFilter;
    private ToggleButton showHiddenToggle;
    private ToggleButton rawJsonToggle;
    private Button refreshButton;
    private Button exportJsonButton;
    private Button exportCsvButton;
    private Label connectionBadge;
    private Label statusLabel;
    private Label summaryTotal;
    private Label summaryHigh;
    private Label summaryFailing;
    private Label summaryReview;
    private ListView<RecommendationItem> taskList;
    private VBox detailPane;
    private SplitPane splitPane;
    private TextArea rawJsonArea;
    private BorderPane root;

    @Override
    public void start(Stage stage) {
        root = new BorderPane();
        root.setStyle("-fx-background-color: #f6f7fb; -fx-font-family: 'Segoe UI', Arial, sans-serif;");

        VBox topContainer = new VBox(12, buildHeaderBar(), buildSummaryStrip(), buildFilterBar());
        topContainer.setPadding(new Insets(16, 20, 12, 20));
        topContainer.setStyle("-fx-background-color: white; -fx-border-color: #e5e8ef; -fx-border-width: 0 0 1 0;");
        root.setTop(topContainer);

        taskList = new ListView<>(visibleItems);
        taskList.setPlaceholder(new Label("No tasks match the current filters."));
        taskList.setCellFactory(list -> new TaskCell());
        taskList.setStyle("-fx-background-color: #f6f7fb; -fx-border-color: transparent;");
        taskList.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> renderDetail(newVal));

        detailPane = new VBox(14);
        detailPane.setPadding(new Insets(20));
        detailPane.setStyle("-fx-background-color: white;");
        ScrollPane detailScroll = new ScrollPane(detailPane);
        detailScroll.setFitToWidth(true);
        detailScroll.setStyle("-fx-background: white; -fx-background-color: white; -fx-border-color: transparent;");

        splitPane = new SplitPane(taskList, detailScroll);
        splitPane.setOrientation(Orientation.HORIZONTAL);
        splitPane.setDividerPositions(0.45);
        root.setCenter(splitPane);

        rawJsonArea = new TextArea();
        rawJsonArea.setEditable(false);
        rawJsonArea.setWrapText(false);
        rawJsonArea.setStyle("-fx-font-family: 'Consolas', 'Courier New', monospace; -fx-font-size: 13px;");

        HBox footer = buildStatusBar();
        root.setBottom(footer);

        wireActions(stage);
        renderDetail(null);

        Scene scene = new Scene(root, 1120, 720);
        stage.setMinWidth(820);
        stage.setMinHeight(560);
        stage.setScene(scene);
        stage.setTitle("DevPulse · Desktop Companion");
        stage.show();

        fetchRecommendations();
    }

    private HBox buildHeaderBar() {
        Label brand = new Label("◈ DevPulse");
        brand.setStyle("-fx-font-size: 20px; -fx-font-weight: bold; -fx-text-fill: #171d30;");

        connectionBadge = new Label("Connecting…");
        connectionBadge.setStyle("-fx-background-color: #f0eefc; -fx-text-fill: #6752d9; -fx-padding: 4 10; -fx-background-radius: 99; -fx-font-size: 12px; -fx-font-weight: bold;");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Label urlLabel = new Label("Backend:");
        urlLabel.setStyle("-fx-text-fill: #596477; -fx-font-size: 12px;");

        baseUrlField = new TextField(DEFAULT_BASE_URL);
        baseUrlField.setPrefWidth(210);
        baseUrlField.setPromptText("http://localhost:8080");

        refreshButton = new Button("Refresh");
        refreshButton.setStyle("-fx-background-color: #6752d9; -fx-text-fill: white; -fx-font-weight: bold; -fx-background-radius: 6; -fx-padding: 7 14;");

        rawJsonToggle = new ToggleButton("Raw JSON");
        rawJsonToggle.setStyle("-fx-background-color: white; -fx-border-color: #dce1e9; -fx-border-radius: 6; -fx-background-radius: 6; -fx-padding: 7 12;");

        exportJsonButton = new Button("Export JSON");
        exportJsonButton.setDisable(true);
        exportJsonButton.setStyle("-fx-background-color: white; -fx-border-color: #dce1e9; -fx-border-radius: 6; -fx-background-radius: 6; -fx-padding: 7 12;");

        exportCsvButton = new Button("Export CSV");
        exportCsvButton.setDisable(true);
        exportCsvButton.setStyle("-fx-background-color: white; -fx-border-color: #dce1e9; -fx-border-radius: 6; -fx-background-radius: 6; -fx-padding: 7 12;");

        HBox bar = new HBox(10, brand, connectionBadge, spacer, urlLabel, baseUrlField, refreshButton, rawJsonToggle, exportJsonButton, exportCsvButton);
        bar.setAlignment(Pos.CENTER_LEFT);
        return bar;
    }

    private HBox buildSummaryStrip() {
        summaryTotal = statValue("0");
        summaryHigh = statValue("0");
        summaryFailing = statValue("0");
        summaryReview = statValue("0");

        HBox strip = new HBox(12,
                statCard("Active tasks", summaryTotal, "#6752d9"),
                statCard("High priority", summaryHigh, "#bd7161"),
                statCard("Failing CI", summaryFailing, "#d47172"),
                statCard("Review requested", summaryReview, "#bc9645"));
        return strip;
    }

    private Label statValue(String initial) {
        Label label = new Label(initial);
        label.setStyle("-fx-font-size: 20px; -fx-font-weight: bold; -fx-text-fill: #202938;");
        return label;
    }

    private VBox statCard(String title, Label valueLabel, String accentColor) {
        Label titleLabel = new Label(title);
        titleLabel.setStyle("-fx-font-size: 12px; -fx-text-fill: #727b8c;");
        VBox box = new VBox(4, titleLabel, valueLabel);
        box.setPadding(new Insets(10, 14, 10, 14));
        box.setStyle("-fx-background-color: #f9fafc; -fx-border-radius: 8; -fx-background-radius: 8; -fx-border-width: 1 1 1 3; -fx-border-color: #e5e8ef #e5e8ef #e5e8ef " + accentColor + ";");
        HBox.setHgrow(box, Priority.ALWAYS);
        return box;
    }

    private HBox buildFilterBar() {
        searchField = new TextField();
        searchField.setPromptText("Search tasks or repositories…");
        HBox.setHgrow(searchField, Priority.ALWAYS);

        repoFilter = new ComboBox<>();
        repoFilter.getItems().add("All repositories");
        repoFilter.setValue("All repositories");

        priorityFilter = new ComboBox<>(FXCollections.observableArrayList("All priorities", "High", "Medium", "Low"));
        priorityFilter.setValue("All priorities");

        kindFilter = new ComboBox<>(FXCollections.observableArrayList("All activity", "Pull request", "Issue", "Failed build"));
        kindFilter.setValue("All activity");

        showHiddenToggle = new ToggleButton("Hidden (0)");
        showHiddenToggle.setTooltip(new Tooltip("Show tasks snoozed or handled in this desktop session"));
        showHiddenToggle.setStyle("-fx-background-color: white; -fx-border-color: #dce1e9; -fx-border-radius: 6; -fx-background-radius: 6; -fx-padding: 6 10;");

        Button clearButton = new Button("Clear");
        clearButton.setOnAction(e -> {
            searchField.clear();
            repoFilter.setValue("All repositories");
            priorityFilter.setValue("All priorities");
            kindFilter.setValue("All activity");
            showHiddenToggle.setSelected(false);
            applyFilters();
        });

        HBox bar = new HBox(8, searchField, repoFilter, priorityFilter, kindFilter, showHiddenToggle, clearButton);
        bar.setAlignment(Pos.CENTER_LEFT);
        return bar;
    }

    private HBox buildStatusBar() {
        statusLabel = new Label("Connect to the local DevPulse backend.");
        statusLabel.setStyle("-fx-text-fill: #596477; -fx-font-size: 12px;");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Label note = new Label("Reads /api/recommendations · Desktop snoozes apply to this view");
        note.setStyle("-fx-text-fill: #8993a2; -fx-font-size: 11px;");
        HBox footer = new HBox(12, statusLabel, spacer, note);
        footer.setPadding(new Insets(10, 20, 10, 20));
        footer.setStyle("-fx-background-color: white; -fx-border-color: #e5e8ef; -fx-border-width: 1 0 0 0;");
        return footer;
    }

    private void wireActions(Stage stage) {
        refreshButton.setOnAction(e -> fetchRecommendations());
        baseUrlField.setOnAction(e -> fetchRecommendations());
        searchField.textProperty().addListener((obs, o, n) -> applyFilters());
        repoFilter.setOnAction(e -> applyFilters());
        priorityFilter.setOnAction(e -> applyFilters());
        kindFilter.setOnAction(e -> applyFilters());
        showHiddenToggle.setOnAction(e -> applyFilters());

        rawJsonToggle.setOnAction(e -> {
            if (rawJsonToggle.isSelected()) {
                rawJsonArea.setText(prettyJson.isEmpty() ? rawJson : prettyJson);
                root.setCenter(rawJsonArea);
            } else {
                root.setCenter(splitPane);
            }
        });

        exportJsonButton.setOnAction(e -> saveFile(stage, "devpulse-recommendations.json", "JSON files", "*.json",
                prettyJson.isEmpty() ? rawJson : prettyJson));
        exportCsvButton.setOnAction(e -> saveFile(stage, "devpulse-recommendations.csv", "CSV files", "*.csv",
                buildCsv(visibleItems)));
    }

    private void fetchRecommendations() {
        String base = baseUrlField.getText() == null ? "" : baseUrlField.getText().trim();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        URI endpoint;
        try {
            endpoint = URI.create(base + "/api/recommendations");
            if (endpoint.getScheme() == null || !List.of("http", "https").contains(endpoint.getScheme().toLowerCase(Locale.ROOT))
                    || endpoint.getHost() == null || endpoint.getHost().isBlank()) {
                throw new IllegalArgumentException("Invalid URL");
            }
        } catch (IllegalArgumentException exception) {
            statusLabel.setText("Enter a valid http:// or https:// backend URL.");
            connectionBadge.setText("Invalid URL");
            return;
        }

        refreshButton.setDisable(true);
        connectionBadge.setText("Syncing…");
        statusLabel.setText("Loading recommendations from " + endpoint + "…");

        Task<FetchResult> request = new Task<>() {
            @Override
            protected FetchResult call() throws Exception {
                try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
                    HttpRequest query = HttpRequest.newBuilder(endpoint)
                            .header("Accept", "application/json")
                            .timeout(Duration.ofSeconds(15))
                            .build();
                    HttpResponse<String> response = client.send(query, HttpResponse.BodyHandlers.ofString());
                    if (response.statusCode() != 200) {
                        throw new IllegalStateException("Backend returned HTTP " + response.statusCode());
                    }
                    String body = response.body();
                    List<RecommendationItem> parsed = parseRecommendations(body);
                    return new FetchResult(body, formatJson(body), parsed);
                }
            }
        };

        request.setOnSucceeded(done -> {
            FetchResult result = request.getValue();
            rawJson = result.raw();
            prettyJson = result.pretty();
            allItems.clear();
            allItems.addAll(result.items());
            refreshFilterChoices();
            applyFilters();
            exportJsonButton.setDisable(allItems.isEmpty() && rawJson.isBlank());
            exportCsvButton.setDisable(allItems.isEmpty());
            rawJsonArea.setText(prettyJson);
            connectionBadge.setText("Connected · " + allItems.size() + " tasks");
            connectionBadge.setStyle("-fx-background-color: #eaf5ef; -fx-text-fill: #2d7a5e; -fx-padding: 4 10; -fx-background-radius: 99; -fx-font-size: 12px; -fx-font-weight: bold;");
            statusLabel.setText("Loaded " + allItems.size() + " prioritized tasks from " + endpoint + ".");
            refreshButton.setDisable(false);
        });

        request.setOnFailed(done -> {
            Throwable err = request.getException();
            connectionBadge.setText("Offline");
            connectionBadge.setStyle("-fx-background-color: #fceeee; -fx-text-fill: #b64e54; -fx-padding: 4 10; -fx-background-radius: 99; -fx-font-size: 12px; -fx-font-weight: bold;");
            statusLabel.setText("Could not load recommendations (" + (err != null ? err.getMessage() : "connection failed") + "). Start the backend and retry.");
            refreshButton.setDisable(false);
        });

        Thread.ofVirtual().start(request);
    }

    private void refreshFilterChoices() {
        String currentRepo = repoFilter.getValue();
        TreeSet<String> repos = new TreeSet<>();
        TreeSet<String> kinds = new TreeSet<>(List.of("Pull request", "Issue", "Failed build"));
        for (RecommendationItem item : allItems) {
            repos.add(item.repository());
            if (!item.kind().isBlank()) {
                kinds.add(item.kind());
            }
        }
        repoFilter.getItems().setAll("All repositories");
        repoFilter.getItems().addAll(repos);
        repoFilter.setValue(repos.contains(currentRepo) ? currentRepo : "All repositories");

        String currentKind = kindFilter.getValue();
        kindFilter.getItems().setAll("All activity");
        kindFilter.getItems().addAll(kinds);
        kindFilter.setValue(kinds.contains(currentKind) ? currentKind : "All activity");
    }

    private void applyFilters() {
        Instant now = Instant.now();
        snoozedUntil.entrySet().removeIf(entry -> !entry.getValue().isAfter(now));

        long hiddenCount = allItems.stream().filter(item -> isHiddenLocally(item.id(), now)).count();
        showHiddenToggle.setText("Hidden (" + hiddenCount + ")");

        String query = searchField.getText() == null ? "" : searchField.getText().trim().toLowerCase(Locale.ROOT);
        String selectedRepo = repoFilter.getValue();
        String selectedPriority = priorityFilter.getValue();
        String selectedKind = kindFilter.getValue();
        boolean showHidden = showHiddenToggle.isSelected();

        List<RecommendationItem> filtered = new ArrayList<>();
        int activeCount = 0;
        int highCount = 0;
        int failingCount = 0;
        int reviewCount = 0;

        for (RecommendationItem item : allItems) {
            boolean hidden = isHiddenLocally(item.id(), now);
            if (!hidden) {
                activeCount++;
                if ("High".equals(item.priority())) {
                    highCount++;
                }
                if (item.failed()) {
                    failingCount++;
                }
                if (item.reviewRequested()) {
                    reviewCount++;
                }
            }
            if (hidden != showHidden) {
                continue;
            }
            if (!query.isEmpty() && !(item.title() + " " + item.repository() + " " + item.id()).toLowerCase(Locale.ROOT).contains(query)) {
                continue;
            }
            if (selectedRepo != null && !"All repositories".equals(selectedRepo) && !item.repository().equals(selectedRepo)) {
                continue;
            }
            if (selectedPriority != null && !"All priorities".equals(selectedPriority) && !item.priority().equals(selectedPriority)) {
                continue;
            }
            if (selectedKind != null && !"All activity".equals(selectedKind) && !item.kind().equals(selectedKind)) {
                continue;
            }
            filtered.add(item);
        }

        summaryTotal.setText(String.valueOf(activeCount));
        summaryHigh.setText(String.valueOf(highCount));
        summaryFailing.setText(String.valueOf(failingCount));
        summaryReview.setText(String.valueOf(reviewCount));

        RecommendationItem previouslySelected = taskList.getSelectionModel().getSelectedItem();
        visibleItems.setAll(filtered);
        if (previouslySelected != null) {
            filtered.stream().filter(i -> i.id().equals(previouslySelected.id())).findFirst()
                    .ifPresentOrElse(taskList.getSelectionModel()::select, () -> {
                        if (!filtered.isEmpty()) {
                            taskList.getSelectionModel().selectFirst();
                        } else {
                            renderDetail(null);
                        }
                    });
        } else if (!filtered.isEmpty()) {
            taskList.getSelectionModel().selectFirst();
        } else {
            renderDetail(null);
        }
        exportCsvButton.setDisable(visibleItems.isEmpty());
    }

    private boolean isHiddenLocally(String id, Instant now) {
        if (handledIds.contains(id)) {
            return true;
        }
        Instant until = snoozedUntil.get(id);
        return until != null && until.isAfter(now);
    }

    private void renderDetail(RecommendationItem item) {
        detailPane.getChildren().clear();
        if (item == null) {
            Label emptyTitle = new Label("Select a task to inspect its priority signals");
            emptyTitle.setStyle("-fx-font-size: 16px; -fx-font-weight: bold; -fx-text-fill: #202938;");
            Label emptyHint = new Label("Click Refresh to connect to the DevPulse backend, or adjust your filters.");
            emptyHint.setWrapText(true);
            emptyHint.setStyle("-fx-text-fill: #727b8c;");
            detailPane.getChildren().addAll(emptyTitle, emptyHint);
            return;
        }

        Label repoLabel = new Label(item.repository() + " · " + relativeAge(item.createdAt()) + " old · " + item.kind());
        repoLabel.setStyle("-fx-text-fill: #6752d9; -fx-font-size: 12px; -fx-font-weight: bold;");

        Label titleLabel = new Label(item.title());
        titleLabel.setWrapText(true);
        titleLabel.setStyle("-fx-font-size: 20px; -fx-font-weight: bold; -fx-text-fill: #202938;");

        Label scoreValue = new Label(String.valueOf(item.score()));
        scoreValue.setStyle("-fx-font-size: 34px; -fx-font-weight: bold; -fx-text-fill: #6752d9;");
        Label scoreMax = new Label("/ 100");
        scoreMax.setStyle("-fx-text-fill: #8993a2; -fx-font-size: 12px;");
        Label priorityBadge = badge(item.priority() + " priority", priorityColor(item.priority()), priorityBg(item.priority()));
        VBox scoreBox = new VBox(2, scoreValue, scoreMax, priorityBadge);
        scoreBox.setAlignment(Pos.CENTER);
        scoreBox.setPadding(new Insets(10, 16, 10, 16));
        scoreBox.setStyle("-fx-background-color: #f5f4fd; -fx-border-color: #ddd7ef; -fx-border-radius: 10; -fx-background-radius: 10;");

        VBox titleBox = new VBox(6, repoLabel, titleLabel);
        HBox.setHgrow(titleBox, Priority.ALWAYS);
        HBox header = new HBox(16, titleBox, scoreBox);
        header.setAlignment(Pos.TOP_LEFT);

        FlowPane chips = new FlowPane(8, 8);
        if (item.failed()) {
            chips.getChildren().add(badge("CI failing", "#b64e54", "#fceeee"));
        }
        if (item.reviewRequested()) {
            chips.getChildren().add(badge("Review requested", "#6752b8", "#f1effb"));
        }
        if (item.critical()) {
            chips.getChildren().add(badge("Critical", "#9c3d59", "#fbeaf0"));
        }
        if (item.recentCommits() > 0) {
            chips.getChildren().add(badge(item.recentCommits() + " recent commits", "#465065", "#eff1f7"));
        }

        HBox actions = new HBox(10);
        actions.setAlignment(Pos.CENTER_LEFT);
        Button openGitHub = new Button("Open on GitHub");
        openGitHub.setStyle("-fx-background-color: #6752d9; -fx-text-fill: white; -fx-font-weight: bold; -fx-background-radius: 6; -fx-padding: 7 13;");
        if (item.url().startsWith("https://")) {
            openGitHub.setOnAction(e -> getHostServices().showDocument(item.url()));
        } else {
            openGitHub.setDisable(true);
            openGitHub.setTooltip(new Tooltip("Sample demo tasks do not link to live GitHub URLs."));
        }
        actions.getChildren().add(openGitHub);

        if (isHiddenLocally(item.id(), Instant.now())) {
            Button restoreBtn = new Button("Restore to queue");
            restoreBtn.setOnAction(e -> {
                handledIds.remove(item.id());
                snoozedUntil.remove(item.id());
                statusLabel.setText("Restored \"" + item.title() + "\" to desktop view.");
                applyFilters();
            });
            actions.getChildren().add(restoreBtn);
        } else {
            Button snoozeBtn = new Button("Snooze 24h");
            snoozeBtn.setOnAction(e -> {
                snoozedUntil.put(item.id(), Instant.now().plus(Duration.ofHours(24)));
                statusLabel.setText("Snoozed \"" + item.title() + "\" for 24h in desktop view.");
                applyFilters();
            });
            Button doneBtn = new Button("Mark handled");
            doneBtn.setOnAction(e -> {
                handledIds.add(item.id());
                statusLabel.setText("Marked \"" + item.title() + "\" handled in desktop view.");
                applyFilters();
            });
            actions.getChildren().addAll(snoozeBtn, doneBtn);
        }

        Button copyBtn = new Button("Copy summary");
        copyBtn.setOnAction(e -> {
            ClipboardContent content = new ClipboardContent();
            content.putString(String.format("[%s · %d/100] %s (%s)", item.priority(), item.score(), item.title(), item.repository()));
            Clipboard.getSystemClipboard().setContent(content);
            statusLabel.setText("Task summary copied to clipboard.");
        });
        actions.getChildren().add(copyBtn);

        Label breakdownHeading = new Label("Score breakdown (" + item.modelVersion() + ")");
        breakdownHeading.setStyle("-fx-font-size: 15px; -fx-font-weight: bold; -fx-text-fill: #202938;");

        VBox factorList = new VBox(12);
        for (FactorItem factor : item.factors()) {
            Label factorName = new Label(factor.factor());
            factorName.setStyle("-fx-font-weight: bold; -fx-text-fill: #202938;");
            Region gap = new Region();
            HBox.setHgrow(gap, Priority.ALWAYS);
            Label pts = new Label("+" + factor.points() + " / " + factor.maximum());
            pts.setStyle("-fx-font-weight: bold; -fx-text-fill: " + factorColor(factor.factor()) + ";");
            HBox row = new HBox(8, factorName, gap, pts);

            ProgressBar bar = new ProgressBar(factor.maximum() > 0 ? (double) factor.points() / factor.maximum() : 0.0);
            bar.setMaxWidth(Double.MAX_VALUE);
            bar.setPrefHeight(8);
            bar.setStyle("-fx-accent: " + factorColor(factor.factor()) + ";");

            Label reason = new Label(factor.reason());
            reason.setWrapText(true);
            reason.setStyle("-fx-font-size: 12px; -fx-text-fill: #727b8c;");

            VBox factorBox = new VBox(4, row, bar, reason);
            factorBox.setPadding(new Insets(10, 12, 10, 12));
            factorBox.setStyle("-fx-background-color: #f9fafc; -fx-border-color: #e5e8ef; -fx-border-radius: 8; -fx-background-radius: 8;");
            factorList.getChildren().add(factorBox);
        }

        detailPane.getChildren().addAll(header, chips, actions, new Separator(), breakdownHeading, factorList);
    }

    private Label badge(String text, String fg, String bg) {
        Label badge = new Label(text);
        badge.setStyle("-fx-text-fill: " + fg + "; -fx-background-color: " + bg + "; -fx-padding: 3 8; -fx-background-radius: 5; -fx-font-size: 11px; -fx-font-weight: bold;");
        return badge;
    }

    private String priorityColor(String priority) {
        return switch (priority) {
            case "High" -> "#bd7161";
            case "Medium" -> "#9a762c";
            default -> "#3d7a64";
        };
    }

    private String priorityBg(String priority) {
        return switch (priority) {
            case "High" -> "#fbebe5";
            case "Medium" -> "#fcf3df";
            default -> "#eaf5ef";
        };
    }

    private String factorColor(String factor) {
        return switch (factor) {
            case "CI failure" -> "#dc5b67";
            case "Task age" -> "#d69334";
            case "Review requested" -> "#7459cf";
            case "Repository activity" -> "#467fd1";
            case "Critical severity" -> "#b73e62";
            default -> "#6752d9";
        };
    }

    private void saveFile(Stage stage, String defaultName, String filterDesc, String pattern, String content) {
        if (content == null || content.isBlank()) {
            statusLabel.setText("Load recommendations before exporting.");
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName(defaultName);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(filterDesc, pattern));
        File file = chooser.showSaveDialog(stage);
        if (file != null) {
            try {
                Files.writeString(file.toPath(), content);
                statusLabel.setText("Export saved to " + file.getName() + ".");
            } catch (IOException exception) {
                statusLabel.setText("Could not save this file. Choose a writable location.");
            }
        }
    }

    private String buildCsv(List<RecommendationItem> items) {
        StringBuilder csv = new StringBuilder("id,repository,title,kind,priority,score,failed,review_requested,critical,recent_commits,created_at,url\n");
        for (RecommendationItem item : items) {
            csv.append(csvCell(item.id())).append(',')
                    .append(csvCell(item.repository())).append(',')
                    .append(csvCell(item.title())).append(',')
                    .append(csvCell(item.kind())).append(',')
                    .append(csvCell(item.priority())).append(',')
                    .append(item.score()).append(',')
                    .append(item.failed()).append(',')
                    .append(item.reviewRequested()).append(',')
                    .append(item.critical()).append(',')
                    .append(item.recentCommits()).append(',')
                    .append(csvCell(item.createdAt())).append(',')
                    .append(csvCell(item.url())).append('\n');
        }
        return csv.toString();
    }

    private static String csvCell(String value) {
        String safe = value == null ? "" : value;
        return "\"" + safe.replace("\"", "\"\"") + "\"";
    }

    private static String relativeAge(String isoTimestamp) {
        if (isoTimestamp == null || isoTimestamp.isBlank()) {
            return "?";
        }
        try {
            long hours = Math.max(0, Duration.between(Instant.parse(isoTimestamp), Instant.now()).toHours());
            return hours >= 24 ? (hours / 24) + "d" : hours + "h";
        } catch (Exception ignored) {
            return isoTimestamp;
        }
    }

    private final class TaskCell extends ListCell<RecommendationItem> {
        @Override
        protected void updateItem(RecommendationItem item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                setText(null);
                setGraphic(null);
                setStyle("-fx-background-color: transparent;");
                return;
            }
            Label meta = new Label(item.repository() + " · " + relativeAge(item.createdAt()) + " old · " + item.kind());
            meta.setStyle("-fx-font-size: 11px; -fx-text-fill: #727b8c;");

            Label title = new Label(item.title());
            title.setWrapText(true);
            title.setStyle("-fx-font-size: 13px; -fx-font-weight: bold; -fx-text-fill: #202938;");

            HBox tags = new HBox(6);
            tags.getChildren().add(badge(item.priority(), priorityColor(item.priority()), priorityBg(item.priority())));
            if (item.failed()) {
                tags.getChildren().add(badge("CI failing", "#b64e54", "#fceeee"));
            }
            if (item.reviewRequested()) {
                tags.getChildren().add(badge("Review", "#6752b8", "#f1effb"));
            }
            if (item.critical()) {
                tags.getChildren().add(badge("Critical", "#9c3d59", "#fbeaf0"));
            }

            VBox left = new VBox(4, meta, title, tags);
            HBox.setHgrow(left, Priority.ALWAYS);

            Label score = new Label(String.valueOf(item.score()));
            score.setStyle("-fx-font-size: 18px; -fx-font-weight: bold; -fx-text-fill: #54536d;");
            Label denom = new Label("/100");
            denom.setStyle("-fx-font-size: 10px; -fx-text-fill: #8993a2;");
            VBox right = new VBox(1, score, denom);
            right.setAlignment(Pos.CENTER_RIGHT);

            HBox card = new HBox(12, left, right);
            card.setAlignment(Pos.CENTER_LEFT);
            card.setPadding(new Insets(10, 12, 10, 12));
            String border = isSelected() ? "#6752d9" : "#e5e8ef";
            String bg = isSelected() ? "#f5f4fd" : "white";
            card.setStyle("-fx-background-color: " + bg + "; -fx-border-color: " + border + "; -fx-border-radius: 8; -fx-background-radius: 8;");

            setGraphic(card);
            setText(null);
            setPadding(new Insets(4, 8, 4, 8));
            setStyle("-fx-background-color: transparent;");
        }
    }

    private record FetchResult(String raw, String pretty, List<RecommendationItem> items) {
    }

    private record FactorItem(String factor, int points, int maximum, String reason) {
    }

    private record RecommendationItem(String id, String repository, String title, String kind,
                                      String createdAt, boolean failed, boolean reviewRequested,
                                      boolean critical, int recentCommits, String url,
                                      int score, String priority, String modelVersion,
                                      List<FactorItem> factors) {
    }

    @SuppressWarnings("unchecked")
    private static List<RecommendationItem> parseRecommendations(String json) {
        Object rootValue = new JsonParser(json).parse();
        if (!(rootValue instanceof List<?> list)) {
            throw new IllegalArgumentException("Expected JSON array from /api/recommendations");
        }
        List<RecommendationItem> result = new ArrayList<>();
        for (Object entry : list) {
            Map<String, Object> rec = (Map<String, Object>) entry;
            Map<String, Object> activity = (Map<String, Object>) rec.get("activity");
            List<Object> rawFactors = (List<Object>) rec.getOrDefault("factors", List.of());
            List<FactorItem> factors = new ArrayList<>();
            for (Object fObj : rawFactors) {
                Map<String, Object> f = (Map<String, Object>) fObj;
                factors.add(new FactorItem(
                        str(f, "factor"),
                        num(f, "points"),
                        num(f, "maximum"),
                        str(f, "reason")));
            }
            result.add(new RecommendationItem(
                    str(activity, "id"),
                    str(activity, "repository"),
                    str(activity, "title"),
                    str(activity, "kind"),
                    str(activity, "createdAt"),
                    bool(activity, "failed"),
                    bool(activity, "reviewRequested"),
                    bool(activity, "critical"),
                    num(activity, "recentCommits"),
                    str(activity, "url"),
                    num(rec, "score"),
                    str(rec, "priority"),
                    str(rec, "modelVersion"),
                    factors));
        }
        return result;
    }

    private static String str(Map<String, Object> map, String key) {
        if (map == null) {
            return "";
        }
        Object v = map.get(key);
        return v == null ? "" : v.toString();
    }

    private static int num(Map<String, Object> map, String key) {
        if (map == null) {
            return 0;
        }
        Object v = map.get(key);
        return v instanceof Number n ? n.intValue() : 0;
    }

    private static boolean bool(Map<String, Object> map, String key) {
        if (map == null) {
            return false;
        }
        return Boolean.TRUE.equals(map.get(key));
    }

    private static String formatJson(String json) {
        StringBuilder out = new StringBuilder();
        int indent = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (escaped) {
                out.append(c);
                escaped = false;
                continue;
            }
            if (c == '\\' && inString) {
                out.append(c);
                escaped = true;
                continue;
            }
            if (c == '"') {
                inString = !inString;
                out.append(c);
                continue;
            }
            if (inString) {
                out.append(c);
                continue;
            }
            switch (c) {
                case '{', '[' -> {
                    out.append(c).append('\n');
                    indent += 2;
                    out.append(" ".repeat(indent));
                }
                case '}', ']' -> {
                    out.append('\n');
                    indent = Math.max(0, indent - 2);
                    out.append(" ".repeat(indent)).append(c);
                }
                case ',' -> out.append(",\n").append(" ".repeat(indent));
                case ':' -> out.append(": ");
                default -> {
                    if (!Character.isWhitespace(c)) {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }

    private static final class JsonParser {
        private final String input;
        private int pos;

        private JsonParser(String input) {
            this.input = input == null ? "" : input;
        }

        private Object parse() {
            Object value = readValue();
            skipWhitespace();
            return value;
        }

        private void skipWhitespace() {
            while (pos < input.length() && Character.isWhitespace(input.charAt(pos))) {
                pos++;
            }
        }

        private Object readValue() {
            skipWhitespace();
            if (pos >= input.length()) {
                throw new IllegalArgumentException("Unexpected end of JSON");
            }
            char c = input.charAt(pos);
            return switch (c) {
                case '"' -> readString();
                case '{' -> readObject();
                case '[' -> readArray();
                case 't' -> expect("true", Boolean.TRUE);
                case 'f' -> expect("false", Boolean.FALSE);
                case 'n' -> expect("null", null);
                default -> readNumber();
            };
        }

        private Map<String, Object> readObject() {
            pos++;
            Map<String, Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (pos < input.length() && input.charAt(pos) == '}') {
                pos++;
                return map;
            }
            while (pos < input.length()) {
                skipWhitespace();
                String key = readString();
                skipWhitespace();
                if (pos >= input.length() || input.charAt(pos) != ':') {
                    throw new IllegalArgumentException("Expected ':' in JSON object");
                }
                pos++;
                map.put(key, readValue());
                skipWhitespace();
                if (pos < input.length() && input.charAt(pos) == ',') {
                    pos++;
                } else {
                    break;
                }
            }
            if (pos >= input.length() || input.charAt(pos) != '}') {
                throw new IllegalArgumentException("Expected '}' in JSON object");
            }
            pos++;
            return map;
        }

        private List<Object> readArray() {
            pos++;
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (pos < input.length() && input.charAt(pos) == ']') {
                pos++;
                return list;
            }
            while (pos < input.length()) {
                list.add(readValue());
                skipWhitespace();
                if (pos < input.length() && input.charAt(pos) == ',') {
                    pos++;
                } else {
                    break;
                }
            }
            if (pos >= input.length() || input.charAt(pos) != ']') {
                throw new IllegalArgumentException("Expected ']' in JSON array");
            }
            pos++;
            return list;
        }

        private String readString() {
            if (input.charAt(pos) != '"') {
                throw new IllegalArgumentException("Expected string");
            }
            pos++;
            StringBuilder sb = new StringBuilder();
            while (pos < input.length()) {
                char c = input.charAt(pos++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c == '\\' && pos < input.length()) {
                    char esc = input.charAt(pos++);
                    switch (esc) {
                        case '"', '\\', '/' -> sb.append(esc);
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'u' -> {
                            sb.append((char) Integer.parseInt(input.substring(pos, pos + 4), 16));
                            pos += 4;
                        }
                        default -> throw new IllegalArgumentException("Invalid JSON escape: \\" + esc);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("Unterminated JSON string");
        }

        private Object expect(String literal, Object value) {
            if (!input.startsWith(literal, pos)) {
                throw new IllegalArgumentException("Unexpected token");
            }
            pos += literal.length();
            return value;
        }

        private BigDecimal readNumber() {
            int start = pos;
            while (pos < input.length() && "0123456789+-.eE".indexOf(input.charAt(pos)) >= 0) {
                pos++;
            }
            return new BigDecimal(input.substring(start, pos));
        }
    }

    public static void main(String[] args) {
        launch(args);
    }
}
