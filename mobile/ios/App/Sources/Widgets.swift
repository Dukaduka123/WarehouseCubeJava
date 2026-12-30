import UIKit

/// A button of the program: filled with its blue (primary) or outlined, with what it does when tapped.
final class ActionButton: UIButton {
    var action: (() -> Void)?
    private let primary: Bool

    init(_ words: String, _ primary: Bool, _ action: (() -> Void)? = nil) {
        self.primary = primary
        self.action = action
        super.init(frame: .zero)
        setTitle(words, for: .normal)
        titleLabel?.font = Fonts.medium(16)
        titleLabel?.adjustsFontSizeToFitWidth = true
        titleLabel?.minimumScaleFactor = 0.7
        titleLabel?.lineBreakMode = .byTruncatingTail
        layer.cornerRadius = 12
        layer.borderWidth = 1
        addTarget(self, action: #selector(tapped), for: .touchUpInside)
        restyle()
    }

    required init?(coder: NSCoder) {
        fatalError("not from a file")
    }

    @objc private func tapped() {
        action?()
    }

    override var isSelected: Bool {
        didSet { restyle() }
    }

    override var isEnabled: Bool {
        didSet { restyle() }
    }

    override var isHighlighted: Bool {
        didSet { alpha = isHighlighted ? 0.7 : isEnabled ? 1 : 0.45 }
    }

    private func restyle() {
        let filled = primary || isSelected
        backgroundColor = filled ? Colors.primary : Colors.secondary
        layer.borderColor = (filled ? Colors.primary : Colors.input).cgColor
        setTitleColor(filled ? .white : Colors.fg, for: .normal)
        setTitleColor(filled ? .white : Colors.fg, for: .selected)
        setTitleColor(filled ? .white : Colors.fg, for: .disabled)
        alpha = isEnabled ? 1 : 0.45
    }

    /// The same button, so high.
    func tall(_ height: CGFloat) -> ActionButton {
        let c = heightAnchor.constraint(equalToConstant: height)
        c.priority = UILayoutPriority(999)
        c.isActive = true
        return self
    }
}

enum Views {
    static func label(_ words: String, _ font: UIFont, _ color: UIColor, _ alignment: NSTextAlignment = .natural) -> UILabel {
        let l = UILabel()
        l.text = words
        l.font = font
        l.textColor = color
        l.textAlignment = alignment
        l.numberOfLines = 0
        return l
    }

    /// A view inside a coloured, rounded box with room around it.
    static func padded(_ inner: UIView, _ color: UIColor, _ radius: CGFloat, _ h: CGFloat, _ v: CGFloat, _ border: UIColor? = nil) -> UIView {
        let box = UIView()
        box.backgroundColor = color
        box.layer.cornerRadius = radius
        if let border = border {
            box.layer.borderWidth = 1
            box.layer.borderColor = border.cgColor
        }
        inner.translatesAutoresizingMaskIntoConstraints = false
        box.addSubview(inner)
        NSLayoutConstraint.activate([
            inner.leadingAnchor.constraint(equalTo: box.leadingAnchor, constant: h),
            inner.trailingAnchor.constraint(equalTo: box.trailingAnchor, constant: -h),
            inner.topAnchor.constraint(equalTo: box.topAnchor, constant: v),
            inner.bottomAnchor.constraint(equalTo: box.bottomAnchor, constant: -v)
        ])
        return box
    }

    static func row(_ views: [UIView], _ spacing: CGFloat = 8, _ equal: Bool = true) -> UIStackView {
        let s = UIStackView(arrangedSubviews: views)
        s.axis = .horizontal
        s.spacing = spacing
        s.alignment = .fill
        s.distribution = equal ? .fillEqually : .fill
        return s
    }

    static func column(_ views: [UIView], _ spacing: CGFloat = 8) -> UIStackView {
        let s = UIStackView(arrangedSubviews: views)
        s.axis = .vertical
        s.spacing = spacing
        s.alignment = .fill
        s.distribution = .fill
        return s
    }

    static func field(_ words: String, _ hint: String, _ keyboard: UIKeyboardType, _ numbers: Bool) -> UITextField {
        let f = UITextField()
        f.text = words
        f.attributedPlaceholder = NSAttributedString(string: hint, attributes: [.foregroundColor: Colors.hintFg])
        f.keyboardType = keyboard
        f.font = numbers ? Fonts.numbers(17) : Fonts.regular(17)
        f.textColor = Colors.fg
        f.backgroundColor = Colors.secondary
        f.layer.cornerRadius = 10
        f.layer.borderWidth = 1
        f.layer.borderColor = Colors.input.cgColor
        f.leftView = UIView(frame: CGRect(x: 0, y: 0, width: 12, height: 1))
        f.leftViewMode = .always
        f.rightView = UIView(frame: CGRect(x: 0, y: 0, width: 12, height: 1))
        f.rightViewMode = .always
        f.autocorrectionType = .no
        f.returnKeyType = .done
        f.keyboardAppearance = .dark
        let c = f.heightAnchor.constraint(equalToConstant: 48)
        c.priority = UILayoutPriority(999)
        c.isActive = true
        return f
    }
}
