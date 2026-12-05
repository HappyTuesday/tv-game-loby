extends RefCounted

enum Phase { PLAYING, CAUGHT, WON }
var cell: Vector2i
var open := false
var phase := Phase.PLAYING
var tick := 0

func step(direction: Vector2i, size: Vector2i, walls: Array[Vector2i], gate: Vector2i) -> bool:
	var next := cell + direction
	if not Rect2i(Vector2i.ZERO, size).has_point(next) or next in walls or (next == gate and not open):
		return false
	cell = next
	return true
