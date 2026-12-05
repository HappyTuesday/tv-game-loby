extends Node2D

const Run = preload("res://room/run_state.gd")
const FloorGrid = preload("res://room/floor.gd")
# Android D-pad key codes, also used by the editor controls below.
const DIRECTIONS := {19: Vector2i.UP, 20: Vector2i.DOWN, 21: Vector2i.LEFT, 22: Vector2i.RIGHT}
var run := Run.new()
var bridge: Object
var spawn: Vector2i
var walls: Array[Vector2i] = []
var held := 0
var repeat_in := 0
var flash := 0
var last_status := ""
var active_cable := Color("#49b69e")
var editor_status: Label

func _ready() -> void:
	spawn = cell_at($Pilot.position)
	for wall in $Walls.get_children():
		walls.append(cell_at(wall.position))
	run.cell = spawn
	if Engine.has_singleton("RobotRoom"):
		bridge = Engine.get_singleton("RobotRoom")
		var saved: PackedInt32Array = bridge.snapshot()
		if saved.size() == 5:
			run.cell = Vector2i(saved[0], saved[1])
			run.tick = saved[2]
			run.open = saved[3] != 0
			run.phase = saved[4]
	else:
		editor_status = Label.new()
		add_child(editor_status)
	refresh()
	get_viewport().size_changed.connect(report_size)
	await RenderingServer.frame_post_draw
	report_size()
	print("RobotRoom first_draw")

func report_size() -> void:
	print("RobotRoom window=", get_window().size, " canvas=", get_viewport().get_visible_rect().size)

# The circuit and rail follow their scene instances when the room is rearranged.
func draw_tracks() -> void:
	var wire: Line2D = $Tracks/Wire
	var pad: Vector2 = $Switch.position
	var gate: Vector2 = $Gate.position
	wire.points = PackedVector2Array([pad, pad + Vector2(0, -35), Vector2(gate.x, pad.y - 35), gate])
	wire.default_color = active_cable if run.open else Color("#688379")
	var start: Vector2 = $Patrol.origin
	$Tracks/Rail.points = PackedVector2Array([start, start + $Patrol.route])

func cell_at(point: Vector2) -> Vector2i:
	return Vector2i(((point - FloorGrid.ORIGIN) / FloorGrid.TILE).round())

func near_switch() -> bool:
	return Vector2(run.cell - cell_at($Switch.position)).length_squared() <= 1.0

func refresh() -> void:
	$Pilot.position = FloorGrid.ORIGIN + Vector2(run.cell) * FloorGrid.TILE
	$Patrol.advance(run.tick)
	draw_tracks()
	for shutter in [$Gate/Shutter, $Gate/Stripe1, $Gate/Stripe2, $Gate/Latch]:
		shutter.visible = not run.open
	$Gate.modulate = Color("#89f3c8") if run.open else Color.WHITE
	$Switch.modulate = Color("#76ffb6") if run.open else Color.WHITE
	$Gem.visible = run.phase != Run.Phase.WON
	$Impact.default_color = Color("#ff776e") if run.phase == Run.Phase.CAUGHT else Color("#ffdb75")
	$Impact.position = $Pilot.position
	$Impact.visible = flash > 0 or run.phase != Run.Phase.PLAYING
	var message := "找到黄色闪电开关"
	if run.phase == Run.Phase.WON:
		message = "拿到能量宝石啦！　按确定再玩"
	elif run.phase == Run.Phase.CAUGHT:
		message = "碰到巡逻机器人了！　按确定重试"
	elif flash > 0:
		message = "前面挡住了，换个方向试试"
	elif run.open:
		message = "门开啦！　穿过门去取金色宝石"
	elif near_switch():
		message = "按确定启动闪电开关"
	if message != last_status:
		last_status = message
		if bridge:
			bridge.status(message)
		else:
			editor_status.text = message

func input_code(code: int) -> void:
	if code == -100 or code == -held:
		held = 0
	elif code == 23:
		if run.phase != Run.Phase.PLAYING:
			run = Run.new()
			run.cell = spawn
			held = 0
			flash = 0
		elif near_switch():
			run.open = true
			flash = 0
		refresh()
	elif DIRECTIONS.has(code) and run.phase == Run.Phase.PLAYING:
		held = code
		repeat_in = 17
		walk()

func walk() -> void:
	var moved := run.step(DIRECTIONS[held], FloorGrid.SIZE, walls, cell_at($Gate.position))
	flash = 0 if moved else 22
	refresh()
	resolve_contact()

func resolve_contact() -> void:
	if $Pilot.position.distance_to($Patrol.position) <= 53:
		run.phase = Run.Phase.CAUGHT
	elif run.open and run.cell == cell_at($Gem.position):
		run.phase = Run.Phase.WON
	if run.phase != Run.Phase.PLAYING:
		held = 0
		refresh()

func _physics_process(_delta: float) -> void:
	if bridge:
		if not bridge.isPlaying():
			held = 0
			return
		var code: int = bridge.nextKey()
		while code != 0:
			input_code(code)
			code = bridge.nextKey()
	if run.phase == Run.Phase.PLAYING:
		run.tick = (run.tick + 1) % $Patrol.cycle_ticks
		$Patrol.advance(run.tick)
		if flash > 0:
			flash -= 1
			if flash == 0:
				refresh()
		if held != 0:
			repeat_in -= 1
			if repeat_in <= 0:
				repeat_in = 10
				walk()
		resolve_contact()
	if bridge:
		bridge.checkpoint(run.cell.x, run.cell.y, run.tick, int(run.open), run.phase)

func _unhandled_key_input(event: InputEvent) -> void:
	if bridge or not event is InputEventKey or event.echo:
		return
	var codes := {KEY_UP: 19, KEY_DOWN: 20, KEY_LEFT: 21, KEY_RIGHT: 22}
	if codes.has(event.keycode):
		input_code(codes[event.keycode] * (1 if event.pressed else -1))
	elif event.keycode in [KEY_ENTER, KEY_KP_ENTER, KEY_SPACE] and not event.pressed:
		input_code(23)
