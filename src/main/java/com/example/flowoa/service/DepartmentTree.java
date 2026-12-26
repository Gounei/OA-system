package com.example.flowoa.service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import com.example.flowoa.domain.Department;
import com.example.flowoa.exception.BusinessException;

/** 由一次部门查询组装的组织快照。先序排列使每个部门与其所有下级占据连续区间。 */
public final class DepartmentTree {
    public record Node(Department department, int depth, String path, boolean hasChildren) {
        public Long id() { return department.getId(); }
    }

    private final List<Node> nodes = new ArrayList<>();
    private final Map<Long, Integer> positions = new HashMap<>();

    DepartmentTree(List<Department> departments) {
        Map<Long, List<Department>> groups = new HashMap<>();
        for (var d : departments) groups.computeIfAbsent(d.getParentId(), key -> new ArrayList<>()).add(d);
        var pending = new ArrayDeque<Node>();
        pushChildren(groups, null, pending);
        while (!pending.isEmpty()) {
            var node = pending.pop();
            positions.put(node.id(), nodes.size());
            nodes.add(node);
            pushChildren(groups, node, pending);
        }
        if (nodes.size() != departments.size()) throw new BusinessException("部门层级异常，请检查上级部门配置");
    }

    private void pushChildren(Map<Long, List<Department>> groups, Node parent, ArrayDeque<Node> stack) {
        var children = groups.getOrDefault(parent == null ? null : parent.id(), List.of());
        for (var d : children.reversed()) {
            String path = parent == null ? d.getName() : parent.path() + " / " + d.getName();
            stack.push(new Node(d, parent == null ? 0 : parent.depth() + 1, path, groups.containsKey(d.getId())));
        }
    }

    public List<Node> nodes() { return List.copyOf(nodes); }

    public Node require(Long id) {
        Integer position = positions.get(id);
        if (position == null) throw new BusinessException("部门不存在或已被删除");
        return nodes.get(position);
    }

    public List<Long> subtree(Long id) {
        var root = require(id);
        int begin = positions.get(id);
        int end = begin + 1;
        while (end < nodes.size() && nodes.get(end).depth() > root.depth()) end++;
        return nodes.subList(begin, end).stream().map(Node::id).toList();
    }

    public List<Node> parentOptions(Long editingId) {
        if (editingId == null) return nodes();
        var excluded = new HashSet<>(subtree(editingId));
        return nodes.stream().filter(n -> !excluded.contains(n.id())).toList();
    }

    Department parentFor(Long editingId, Long parentId) {
        if (parentId == null) return null;
        if (!positions.containsKey(parentId)) throw new BusinessException("上级部门不存在，请重新选择");
        if (editingId != null && subtree(editingId).contains(parentId)) {
            throw new BusinessException("不能将本部门或其下级设为上级部门");
        }
        return require(parentId).department();
    }
}
